package com.synch.remote.shared.discovery

import com.synch.remote.shared.protocol.CytvConstants
import com.synch.remote.shared.protocol.ReceiverStatus
import com.synch.remote.shared.protocol.TvPlatform
import kotlinx.serialization.Serializable

@Serializable
data class LocalInterfaceSubnet(
    val interfaceName: String,
    val ipAddress: String,
    val prefixLength: Int,
    val isLikelyHotspot: Boolean
)

@Serializable
data class ArpEntry(
    val ipAddress: String,
    val hwType: String,
    val flags: String,
    val macAddress: String,
    val device: String
) {
    val isReachableOrStale: Boolean
        get() = flags != "0x0" && macAddress != "00:00:00:00:00:00"
}

object HotspotSubnetScanner {

    val HOTSPOT_IFACE_PREFIXES = listOf("ap", "swlan", "softap", "wlan", "bridge", "en")

    fun isHotspotInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return HOTSPOT_IFACE_PREFIXES.any { lower.startsWith(it) }
    }

    fun isHotspotIpRange(ip: String): Boolean =
        ip.startsWith("192.168.43.") ||
            ip.startsWith("192.168.49.") ||
            ip.startsWith("172.20.10.") ||
            ip.startsWith("10.")

    /**
     * Parses Linux / Android `/proc/net/arp` table into active peer entries.
     */
    fun parseProcNetArp(arpTableText: String): List<ArpEntry> {
        val lines = arpTableText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("IP address", ignoreCase = true) }

        return lines.mapNotNull { line ->
            val cols = line.split(Regex("\\s+"))
            if (cols.size < 6) return@mapNotNull null
            val entry = ArpEntry(
                ipAddress = cols[0],
                hwType = cols[1],
                flags = cols[2],
                macAddress = cols[3].lowercase(),
                device = cols[5]
            )
            if (entry.isReachableOrStale) entry else null
        }.toList()
    }

    /**
     * Enumerates candidate IPv4 host addresses in the given subnet, prioritizing hotspot /24 and iOS /28 ranges.
     */
    fun enumerateIpv4SubnetCandidates(localIp: String, prefixLength: Int): List<String> {
        val parts = localIp.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return emptyList()

        val ipInt = (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
        // Cap scan radius to /24 (254 hosts) on large subnets like 10.x.x.x so hotspot scans finish in <2s.
        val effectivePrefix = prefixLength.coerceIn(24, 30)
        val mask = (-1 shl (32 - effectivePrefix))
        val network = ipInt and mask
        val broadcast = network or mask.inv()

        val hosts = mutableListOf<String>()
        for (addr in (network + 1) until broadcast) {
            if (addr == ipInt) continue
            hosts += "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"
        }
        return hosts
    }

    val PROBE_PORTS: List<Int> = listOf(
        CytvConstants.RECEIVER_PORT,
        CytvConstants.ANDROID_GTV_CONTROL_PORT,
        CytvConstants.ANDROID_ADB_PORT,
        CytvConstants.TIZEN_WS_PORT,
        CytvConstants.TIZEN_WSS_PORT,
        CytvConstants.WEBOS_WS_PORT,
        CytvConstants.ROKU_ECP_PORT,
        CytvConstants.VIDAA_MQTT_PORT,
        CytvConstants.TVOS_AIRPLAY_PORT
    )

    fun inferPlatform(
        openPorts: Set<Int>,
        helloStatus: ReceiverStatus? = null,
        ssdpServerHeader: String? = null
    ): Pair<TvPlatform, Int> {
        if (helloStatus != null) {
            val primaryPort = when (helloStatus.platform) {
                TvPlatform.ANDROID_TV, TvPlatform.GOOGLE_TV, TvPlatform.FIRE_OS ->
                    when {
                        CytvConstants.ANDROID_GTV_CONTROL_PORT in openPorts -> CytvConstants.ANDROID_GTV_CONTROL_PORT
                        CytvConstants.ANDROID_ADB_PORT in openPorts -> CytvConstants.ANDROID_ADB_PORT
                        else -> CytvConstants.RECEIVER_PORT
                    }
                TvPlatform.TIZEN -> CytvConstants.TIZEN_WSS_PORT
                TvPlatform.WEBOS -> CytvConstants.WEBOS_WS_PORT
                TvPlatform.ROKU -> CytvConstants.ROKU_ECP_PORT
                TvPlatform.VIDAA -> CytvConstants.VIDAA_MQTT_PORT
                TvPlatform.TVOS -> CytvConstants.TVOS_AIRPLAY_PORT
                TvPlatform.VEGA_OS, TvPlatform.UNKNOWN -> CytvConstants.RECEIVER_PORT
            }
            return helloStatus.platform to primaryPort
        }

        val serverLower = ssdpServerHeader?.lowercase().orEmpty()
        return when {
            CytvConstants.ROKU_ECP_PORT in openPorts || "roku" in serverLower ->
                TvPlatform.ROKU to CytvConstants.ROKU_ECP_PORT
            CytvConstants.WEBOS_WS_PORT in openPorts || CytvConstants.WEBOS_WSS_PORT in openPorts || "webos" in serverLower ->
                TvPlatform.WEBOS to CytvConstants.WEBOS_WS_PORT
            CytvConstants.TIZEN_WSS_PORT in openPorts || CytvConstants.TIZEN_WS_PORT in openPorts || "samsung" in serverLower ->
                TvPlatform.TIZEN to (if (CytvConstants.TIZEN_WSS_PORT in openPorts) CytvConstants.TIZEN_WSS_PORT else CytvConstants.TIZEN_WS_PORT)
            CytvConstants.VIDAA_MQTT_PORT in openPorts || "hisense" in serverLower || "vidaa" in serverLower ->
                TvPlatform.VIDAA to CytvConstants.VIDAA_MQTT_PORT
            CytvConstants.TVOS_AIRPLAY_PORT in openPorts || "airplay" in serverLower || "apple" in serverLower ->
                TvPlatform.TVOS to CytvConstants.TVOS_AIRPLAY_PORT
            CytvConstants.ANDROID_GTV_CONTROL_PORT in openPorts ->
                TvPlatform.GOOGLE_TV to CytvConstants.ANDROID_GTV_CONTROL_PORT
            CytvConstants.ANDROID_ADB_PORT in openPorts ->
                TvPlatform.ANDROID_TV to CytvConstants.ANDROID_ADB_PORT
            CytvConstants.RECEIVER_PORT in openPorts ->
                TvPlatform.VEGA_OS to CytvConstants.RECEIVER_PORT
            else -> TvPlatform.UNKNOWN to 0
        }
    }
}
