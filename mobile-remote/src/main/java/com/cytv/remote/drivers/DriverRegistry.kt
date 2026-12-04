package com.cytv.remote.drivers

import android.content.Context
import com.cytv.remote.shared.discovery.HotspotSubnetScanner
import com.cytv.remote.shared.discovery.PlatformNetworkProbe
import com.cytv.remote.shared.driver.DiscoveredTv
import com.cytv.remote.shared.driver.TvControlDriver
import com.cytv.remote.shared.protocol.CytvConstants
import com.cytv.remote.shared.protocol.CytvProtocolCodec
import com.cytv.remote.shared.protocol.ReceiverStatus
import com.cytv.remote.shared.protocol.TvPlatform
import com.cytv.remote.shared.protocol.WsMessage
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object DriverFactory {
    fun create(
        platform: TvPlatform,
        context: Context? = null,
        onPairingSecret: (host: String, secret: String) -> Unit = { _, _ -> }
    ): TvControlDriver = when (platform) {
        TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV, TvPlatform.FIRE_OS ->
            AndroidTvFireOsDriver(context, platform)
        TvPlatform.VEGA_OS -> VegaOsDriver(context)
        TvPlatform.TIZEN -> TizenDriver(onPairingSecret)
        TvPlatform.WEBOS -> WebOsDriver(onPairingSecret)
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
    private val probe: PlatformNetworkProbe = PlatformNetworkProbe()
) {
    suspend fun scan(): List<DiscoveredTv> = coroutineScope {
        val subnets = probe.listHotspotAndLanSubnets()
        val arpEntries = probe.readArpTableEntries()

        val broadcastIps = subnets.map { subnet ->
            val parts = subnet.ipAddress.split('.')
            if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.255" else "255.255.255.255"
        }
        val udpHellos = probe.sendUdpDiscoveryBroadcast(broadcastIps, timeoutMs = 800)
            .mapNotNull { (ip, raw) ->
                val st = CytvProtocolCodec.parseDiscoveryHello(raw)
                if (st != null && ip.isNotBlank()) ip to st else null
            }.toMap()

        val candidateIps = linkedSetOf<String>()
        candidateIps += udpHellos.keys
        candidateIps += arpEntries.map { it.ipAddress }
        for (subnet in subnets.take(2)) {
            candidateIps += HotspotSubnetScanner.enumerateIpv4SubnetCandidates(subnet.ipAddress, subnet.prefixLength)
        }

        val semaphore = Semaphore(48)
        val arpMap = arpEntries.associateBy { it.ipAddress }

        candidateIps.map { ip ->
            async {
                semaphore.withPermit {
                    val openPorts = mutableSetOf<Int>()
                    for (port in HotspotSubnetScanner.PROBE_PORTS) {
                        if (probe.probeTcpPort(ip, port, timeoutMs = 220)) {
                            openPorts += port
                        }
                    }
                    val hello = udpHellos[ip]
                    if (openPorts.isEmpty() && hello == null) return@withPermit null

                    val (platform, primaryPort) = HotspotSubnetScanner.inferPlatform(openPorts, hello)
                    val name = hello?.deviceName ?: "${platform.name.replace('_', ' ')} ($ip)"
                    DiscoveredTv(
                        id = "$ip:$platform",
                        name = name,
                        ip = ip,
                        platform = platform,
                        controlPort = primaryPort,
                        receiverPort = if (CytvConstants.RECEIVER_PORT in openPorts || hello != null) CytvConstants.RECEIVER_PORT else null,
                        macAddress = arpMap[ip]?.macAddress,
                        supportsReceiver8765 = CytvConstants.RECEIVER_PORT in openPorts || hello != null,
                        rawFingerprint = "ports=$openPorts"
                    )
                }
            }
        }.awaitAll().filterNotNull().sortedByDescending { it.supportsReceiver8765 }
    }
}
