package com.synch.remote.drivers

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.synch.remote.shared.discovery.PlatformNetworkProbe
import com.synch.remote.shared.driver.DiscoveredTv
import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.ReceiverStatus
import com.synch.remote.shared.protocol.TvPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL

data class SsdpDiscoveryHint(
    val ip: String,
    val server: String = "",
    val st: String = "",
    val usn: String = "",
    val location: String = ""
)

/**
 * Probes any TV IP concurrently across all supported TV OS protocols with short timeouts
 * and cancels remaining probes as soon as a definitive OS/model fingerprint is found.
 */
class TvFingerprintProber(
    private val networkProbe: PlatformNetworkProbe = PlatformNetworkProbe()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun probeIp(
        ip: String,
        macAddress: String? = null,
        receiverHello: ReceiverStatus? = null,
        ssdpHint: SsdpDiscoveryHint? = null,
        mdnsName: String? = null,
        mdnsPlatformHint: TvPlatform? = null
    ): DiscoveredTv? = withContext(Dispatchers.IO) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return@withContext null

        // Fast-path if we already have a Receiver hello
        if (receiverHello != null) {
            val os = inferAndroidOrFireOs(receiverHello.deviceName, ssdpHint)
            return@withContext DiscoveredTv(
                id = "$cleanIp:$os",
                name = receiverHello.deviceName,
                ip = cleanIp,
                platform = os,
                controlPort = CytvConstants.RECEIVER_PORT,
                receiverPort = CytvConstants.RECEIVER_PORT,
                macAddress = macAddress,
                supportsReceiver8765 = true,
                rawFingerprint = "receiver8765:${receiverHello.deviceName}"
            )
        }

        coroutineScope {
            // Check receiver :8765 in parallel with OS probes
            val receiverOpenAsync = async { networkProbe.probeTcpPort(cleanIp, CytvConstants.RECEIVER_PORT, 350) }

            val probes = listOf(
                async { probeTizen(cleanIp, macAddress) },
                async { probeRoku(cleanIp, macAddress) },
                async { probeCastOrAndroid(cleanIp, macAddress, mdnsName, mdnsPlatformHint, ssdpHint) },
                async { probeWebOs(cleanIp, macAddress, ssdpHint) },
                async { probeAndroidControlPorts(cleanIp, macAddress, mdnsName, mdnsPlatformHint, ssdpHint) }
            )

            // Race probes: take the first definitive non-null result, then cancel the rest
            var winner: DiscoveredTv? = null
            val remaining = probes.toMutableList()
            while (remaining.isNotEmpty() && winner == null) {
                val (finished, result) = select<Pair<kotlinx.coroutines.Deferred<DiscoveredTv?>, DiscoveredTv?>> {
                    remaining.forEach { deferred ->
                        deferred.onAwait { value -> deferred to value }
                    }
                }
                remaining.remove(finished)
                if (result != null) {
                    winner = result
                }
            }
            remaining.forEach { it.cancel() }

            val hasReceiver = runCatching { receiverOpenAsync.await() }.getOrDefault(false)
            if (winner != null) {
                if (hasReceiver && !winner.supportsReceiver8765) {
                    winner.copy(
                        receiverPort = CytvConstants.RECEIVER_PORT,
                        supportsReceiver8765 = true
                    )
                } else {
                    winner
                }
            } else if (hasReceiver) {
                val os = mdnsPlatformHint ?: inferAndroidOrFireOs(mdnsName.orEmpty(), ssdpHint)
                DiscoveredTv(
                    id = "$cleanIp:$os",
                    name = mdnsName?.takeIf { it.isNotBlank() } ?: "CYTV Receiver ($cleanIp)",
                    ip = cleanIp,
                    platform = os,
                    controlPort = CytvConstants.RECEIVER_PORT,
                    receiverPort = CytvConstants.RECEIVER_PORT,
                    macAddress = macAddress,
                    supportsReceiver8765 = true,
                    rawFingerprint = "receiver8765"
                )
            } else {
                null
            }
        }
    }

    private fun probeTizen(ip: String, macAddress: String?): DiscoveredTv? {
        val body = httpGet("http://$ip:${CytvConstants.TIZEN_WS_PORT}/api/v2/", 550) ?: return null
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val dev = root["device"]?.jsonObject ?: return@runCatching null
            val friendly = dev["name"]?.jsonPrimitive?.content?.trim()
            val model = dev["modelName"]?.jsonPrimitive?.content?.trim()
            val os = dev["OS"]?.jsonPrimitive?.content?.trim() ?: "Tizen"
            val wifiMac = dev["wifiMac"]?.jsonPrimitive?.content?.trim()?.lowercase() ?: macAddress
            val displayName = listOfNotNull(friendly, model)
                .distinct()
                .joinToString(" · ")
                .ifBlank { "Samsung Tizen ($ip)" }

            DiscoveredTv(
                id = "$ip:${TvPlatform.TIZEN}",
                name = displayName,
                ip = ip,
                platform = TvPlatform.TIZEN,
                controlPort = CytvConstants.TIZEN_WSS_PORT,
                macAddress = wifiMac,
                rawFingerprint = "Tizen $os ($model)"
            )
        }.getOrNull()
    }

    private fun probeRoku(ip: String, macAddress: String?): DiscoveredTv? {
        val xml = httpGet("http://$ip:${CytvConstants.ROKU_ECP_PORT}/query/device-info", 550) ?: return null
        if (!xml.contains("<device-info", ignoreCase = true) && !xml.contains("<model-name", ignoreCase = true)) {
            return null
        }
        val friendly = extractXmlTag(xml, "friendly-device-name") ?: extractXmlTag(xml, "user-device-name")
        val model = extractXmlTag(xml, "model-name")
        val wifiMac = (extractXmlTag(xml, "wifi-mac") ?: extractXmlTag(xml, "ethernet-mac"))?.lowercase() ?: macAddress
        val displayName = listOfNotNull(friendly, model)
            .distinct()
            .joinToString(" · ")
            .ifBlank { "Roku TV ($ip)" }

        return DiscoveredTv(
            id = "$ip:${TvPlatform.ROKU}",
            name = displayName,
            ip = ip,
            platform = TvPlatform.ROKU,
            controlPort = CytvConstants.ROKU_ECP_PORT,
            macAddress = wifiMac,
            rawFingerprint = "Roku ($model)"
        )
    }

    private fun probeCastOrAndroid(
        ip: String,
        macAddress: String?,
        mdnsName: String?,
        mdnsPlatformHint: TvPlatform?,
        ssdpHint: SsdpDiscoveryHint?
    ): DiscoveredTv? {
        val xml = httpGet("http://$ip:8008/ssdp/device-desc.xml", 550) ?: return null
        val friendly = extractXmlTag(xml, "friendlyName") ?: mdnsName
        val manufacturer = extractXmlTag(xml, "manufacturer").orEmpty()
        val model = extractXmlTag(xml, "modelName").orEmpty()
        val combined = "$friendly $manufacturer $model ${ssdpHint?.server.orEmpty()}"
        val platform = when {
            mdnsPlatformHint != null -> mdnsPlatformHint
            combined.contains("amazon", ignoreCase = true) ||
                combined.contains("aft", ignoreCase = true) ||
                combined.contains("fire", ignoreCase = true) -> TvPlatform.FIRE_OS
            combined.contains("google", ignoreCase = true) -> TvPlatform.GOOGLE_TV
            else -> TvPlatform.ANDROID_TV
        }
        val displayName = listOfNotNull(
            friendly?.takeIf { it.isNotBlank() },
            model.takeIf { it.isNotBlank() && !friendly.orEmpty().contains(it, ignoreCase = true) }
        ).joinToString(" · ").ifBlank { "${platform.name.replace('_', ' ')} ($ip)" }

        return DiscoveredTv(
            id = "$ip:$platform",
            name = displayName,
            ip = ip,
            platform = platform,
            controlPort = CytvConstants.ANDROID_GTV_CONTROL_PORT,
            macAddress = macAddress,
            rawFingerprint = "cast:$manufacturer $model".trim()
        )
    }

    private fun probeWebOs(
        ip: String,
        macAddress: String?,
        ssdpHint: SsdpDiscoveryHint?
    ): DiscoveredTv? {
        val ssdpIsLg = ssdpHint != null && (
            ssdpHint.st.contains("webos", ignoreCase = true) ||
                ssdpHint.server.contains("webos", ignoreCase = true) ||
                ssdpHint.usn.contains("lge", ignoreCase = true)
            )
        val open = tcpConnect(ip, CytvConstants.WEBOS_WS_PORT, 420) ||
            tcpConnect(ip, CytvConstants.WEBOS_WSS_PORT, 420)
        if (!open && !ssdpIsLg) return null

        val descXml = ssdpHint?.location?.takeIf { it.isNotBlank() }?.let { httpGet(it, 450) }
        val friendly = descXml?.let { extractXmlTag(it, "friendlyName") }
        val model = descXml?.let { extractXmlTag(it, "modelName") }
        val displayName = listOfNotNull(friendly, model)
            .distinct()
            .joinToString(" · ")
            .ifBlank { "LG webOS TV ($ip)" }

        return DiscoveredTv(
            id = "$ip:${TvPlatform.WEBOS}",
            name = displayName,
            ip = ip,
            platform = TvPlatform.WEBOS,
            controlPort = CytvConstants.WEBOS_WS_PORT,
            macAddress = macAddress,
            rawFingerprint = "webOS"
        )
    }

    private fun probeAndroidControlPorts(
        ip: String,
        macAddress: String?,
        mdnsName: String?,
        mdnsPlatformHint: TvPlatform?,
        ssdpHint: SsdpDiscoveryHint?
    ): DiscoveredTv? {
        val gtvOpen = tcpConnect(ip, CytvConstants.ANDROID_GTV_CONTROL_PORT, 450)
        val adbOpen = tcpConnect(ip, CytvConstants.ANDROID_ADB_PORT, 450)
        if (!gtvOpen && !adbOpen) return null

        val os = mdnsPlatformHint ?: inferAndroidOrFireOs(mdnsName.orEmpty(), ssdpHint)
        val name = mdnsName?.takeIf { it.isNotBlank() } ?: "${os.name.replace('_', ' ')} ($ip)"
        return DiscoveredTv(
            id = "$ip:$os",
            name = name,
            ip = ip,
            platform = os,
            controlPort = if (gtvOpen) CytvConstants.ANDROID_GTV_CONTROL_PORT else CytvConstants.ANDROID_ADB_PORT,
            macAddress = macAddress,
            rawFingerprint = "gtv=$gtvOpen,adb=$adbOpen"
        )
    }

    private fun inferAndroidOrFireOs(name: String, ssdpHint: SsdpDiscoveryHint?): TvPlatform {
        val text = "$name ${ssdpHint?.server.orEmpty()} ${ssdpHint?.usn.orEmpty()}"
        return when {
            text.contains("amazon", ignoreCase = true) ||
                text.contains("aft", ignoreCase = true) ||
                text.contains("fire", ignoreCase = true) -> TvPlatform.FIRE_OS
            text.contains("google tv", ignoreCase = true) ||
                text.contains("chromecast", ignoreCase = true) -> TvPlatform.GOOGLE_TV
            else -> TvPlatform.ANDROID_TV
        }
    }

    suspend fun discoverSsdp(timeoutMs: Int = 700): Map<String, SsdpDiscoveryHint> = withContext(Dispatchers.IO) {
        val hints = linkedMapOf<String, SsdpDiscoveryHint>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val group = InetAddress.getByName("239.255.255.250")
                val targets = listOf(
                    "ssdp:all",
                    "roku:ecp",
                    "urn:lge-com:service:webos-second-screen:1",
                    "urn:dial-multiscreen-org:service:dial:1"
                )
                for (st in targets) {
                    val req = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: $st\r\n\r\n"
                        ).encodeToByteArray()
                    socket.send(DatagramPacket(req, req.size, group, 1900))
                }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        socket.receive(pkt)
                        val ip = pkt.address.hostAddress.orEmpty()
                        if (ip.isBlank()) continue
                        val raw = pkt.data.decodeToString(0, pkt.length)
                        val server = extractHeader(raw, "SERVER")
                        val respSt = extractHeader(raw, "ST")
                        val usn = extractHeader(raw, "USN")
                        val loc = extractHeader(raw, "LOCATION")
                        hints[ip] = SsdpDiscoveryHint(ip, server, respSt, usn, loc)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                }
            }
        }
        hints
    }

    suspend fun discoverMdns(
        context: Context?,
        timeoutMs: Int = 850
    ): Map<String, Pair<String, TvPlatform>> = withContext(Dispatchers.Main) {
        if (context == null) return@withContext emptyMap()
        val nsd = context.getSystemService(NsdManager::class.java) ?: return@withContext emptyMap()
        val found = linkedMapOf<String, Pair<String, TvPlatform>>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()

        fun startServiceDiscovery(serviceType: String, hintPlatform: TvPlatform) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        nsd.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val hostIp = serviceInfo.host?.hostAddress ?: return
                                val name = serviceInfo.serviceName.orEmpty().trim()
                                found[hostIp] = name to hintPlatform
                            }
                        })
                    }
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            listeners += listener
            runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
        }

        startServiceDiscovery("_androidtvremote2._tcp.", TvPlatform.ANDROID_TV)
        startServiceDiscovery("_googlecast._tcp.", TvPlatform.GOOGLE_TV)

        withTimeoutOrNull(timeoutMs.toLong()) {
            kotlinx.coroutines.delay(timeoutMs.toLong())
        }

        listeners.forEach { listener ->
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        found
    }

    private fun httpGet(urlString: String, timeoutMs: Int): String? = runCatching {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun tcpConnect(ip: String, port: Int, timeoutMs: Int): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    private fun extractXmlTag(xml: String, tag: String): String? {
        val m = Regex("""<$tag\b[^>]*>([^<]+)</$tag>""", RegexOption.IGNORE_CASE).find(xml)
        return m?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractHeader(raw: String, name: String): String {
        val line = raw.lineSequence().firstOrNull {
            it.startsWith("$name:", ignoreCase = true)
        } ?: return ""
        return line.substringAfter(':').trim()
    }
}
