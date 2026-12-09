package com.synch.remote.drivers

import android.content.Context
import com.synch.remote.shared.discovery.HotspotSubnetScanner
import com.synch.remote.shared.discovery.PlatformNetworkProbe
import com.synch.remote.shared.driver.DiscoveredTv
import com.synch.remote.shared.driver.TvControlDriver
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.CytvProtocolCodec
import com.synch.remote.shared.protocol.ReceiverStatus
import com.synch.remote.shared.protocol.TvPlatform
import com.synch.remote.shared.protocol.WsMessage
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

object DriverFactory {
    fun create(
        platform: TvPlatform,
        context: Context? = null,
        onPairingSecret: (host: String, secret: String) -> Unit = { _, _ -> },
        onModelNameReceived: (host: String, modelName: String) -> Unit = { _, _ -> }
    ): TvControlDriver = when (platform) {
        TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV, TvPlatform.FIRE_OS ->
            AndroidTvFireOsDriver(context, platform)
        TvPlatform.VEGA_OS -> VegaOsDriver(context)
        TvPlatform.TIZEN -> TizenDriver(onPairingSecret)
        TvPlatform.WEBOS -> WebOsDriver(onPairingSecret, onModelNameReceived)
        TvPlatform.ROKU -> RokuEcpDriver()
        TvPlatform.VIDAA -> VidaaDriver()
        TvPlatform.TVOS -> TvOsDriver()
        TvPlatform.UNKNOWN -> AndroidTvFireOsDriver(context, TvPlatform.ANDROID_TV)
    }
}

class ReceiverWsClient {
    private val client = HttpClient(CIO) { install(WebSockets) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: WebSocketSession? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _status = MutableStateFlow<ReceiverStatus?>(null)
    val status: StateFlow<ReceiverStatus?> = _status.asStateFlow()

    private val _incoming = MutableSharedFlow<WsMessage>(extraBufferCapacity = 32)
    val incoming: SharedFlow<WsMessage> = _incoming.asSharedFlow()

    suspend fun connect(host: String, port: Int = CytvConstants.RECEIVER_PORT): Result<Unit> = runCatching {
        session?.close()
        val ws = client.webSocketSession("ws://$host:$port/ws")
        session = ws
        _connected.value = true
        scope.launch {
            runCatching {
                for (frame in ws.incoming) {
                    if (frame is Frame.Text) {
                        val msg = CytvProtocolCodec.decode(frame.readText())
                        if (msg is WsMessage.Pong) {
                            _status.value = msg.status
                        }
                        _incoming.tryEmit(msg)
                    }
                }
            }
            _connected.value = false
        }
        send(WsMessage.Ping(System.currentTimeMillis()))
    }

    suspend fun send(message: WsMessage): Result<Unit> = runCatching {
        val ws = session ?: error("Receiver WS not connected")
        ws.send(Frame.Text(CytvProtocolCodec.encode(message)))
    }

    suspend fun disconnect() {
        runCatching { session?.close() }
        session = null
        _connected.value = false
    }
}

class HotspotTvDiscoveryEngine(
    private val probe: PlatformNetworkProbe = PlatformNetworkProbe(),
    private val context: Context? = null,
    private val prober: TvFingerprintProber = TvFingerprintProber(probe)
) {
    suspend fun scan(onTvFound: (DiscoveredTv) -> Unit = {}): List<DiscoveredTv> = coroutineScope {
        val subnets = probe.listHotspotAndLanSubnets()
        val arpEntries = probe.readArpTableEntries()
        val arpMap = arpEntries.associateBy { it.ipAddress }

        val broadcastIps = subnets.map { subnet ->
            val parts = subnet.ipAddress.split('.')
            if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.255" else "255.255.255.255"
        }

        val udpAsync = async {
            probe.sendUdpDiscoveryBroadcast(broadcastIps, timeoutMs = 650)
                .mapNotNull { (ip, raw) ->
                    val st = CytvProtocolCodec.parseDiscoveryHello(raw)
                    if (st != null && ip.isNotBlank()) ip to st else null
                }.toMap()
        }
        val ssdpAsync = async { prober.discoverSsdp(timeoutMs = 700) }
        val mdnsAsync = async { prober.discoverMdns(context, timeoutMs = 800) }

        val candidateIps = linkedSetOf<String>()
        candidateIps += arpEntries.map { it.ipAddress }
        for (subnet in subnets.take(2)) {
            candidateIps += HotspotSubnetScanner.enumerateIpv4SubnetCandidates(
                subnet.ipAddress,
                subnet.prefixLength
            )
        }

        val foundByIp = linkedMapOf<String, DiscoveredTv>()
        val mutex = Mutex()
        val semaphore = Semaphore(64)

        suspend fun registerHit(tv: DiscoveredTv) {
            val added = mutex.withLock {
                val existing = foundByIp[tv.ip]
                if (existing == null || (!existing.supportsReceiver8765 && tv.supportsReceiver8765)) {
                    foundByIp[tv.ip] = tv
                    true
                } else {
                    false
                }
            }
            if (added) onTvFound(tv)
        }

        // Fast-path multicast/broadcast hits as soon as they arrive
        val multicastJob = launch {
            val udpHellos = udpAsync.await()
            val ssdpHints = ssdpAsync.await()
            val mdnsHits = mdnsAsync.await()
            val priorityIps = (udpHellos.keys + ssdpHints.keys + mdnsHits.keys).distinct()
            priorityIps.map { ip ->
                async {
                    val mdns = mdnsHits[ip]
                    val tv = prober.probeIp(
                        ip = ip,
                        macAddress = arpMap[ip]?.macAddress,
                        receiverHello = udpHellos[ip],
                        ssdpHint = ssdpHints[ip],
                        mdnsName = mdns?.first,
                        mdnsPlatformHint = mdns?.second
                    )
                    if (tv != null) registerHit(tv)
                }
            }.awaitAll()
        }

        // Bounded-concurrency subnet TCP sweep with parallel port checks per host
        val sweepJob = launch {
            candidateIps.map { ip ->
                async {
                    semaphore.withPermit {
                        val anyOpen = coroutineScope {
                            HotspotSubnetScanner.PROBE_PORTS.map { port ->
                                async { probe.probeTcpPort(ip, port, timeoutMs = 220) }
                            }.awaitAll().any { it }
                        }
                        if (!anyOpen) return@withPermit
                        val alreadyFound = mutex.withLock { foundByIp.containsKey(ip) }
                        if (alreadyFound) return@withPermit

                        val tv = prober.probeIp(ip = ip, macAddress = arpMap[ip]?.macAddress)
                        if (tv != null) registerHit(tv)
                    }
                }
            }.awaitAll()
        }

        multicastJob.join()
        sweepJob.join()

        mutex.withLock {
            foundByIp.values
                .sortedByDescending { it.supportsReceiver8765 }
                .toList()
        }
    }
}
