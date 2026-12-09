package com.synch.remote.shared.discovery

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.sockaddr_in

/**
 * iOS hotspot discovery probe (`172.20.10.0/28` + `bridge100`/`en0`).
 * Actual UDP/TCP socket scanning on iOS is bridged through Network.framework in Swift (`IosNetworkBridge`)
 * and can also enumerate local interfaces directly via POSIX `getifaddrs`.
 */
@OptIn(ExperimentalForeignApi::class)
actual class PlatformNetworkProbe actual constructor() {

    actual suspend fun listHotspotAndLanSubnets(): List<LocalInterfaceSubnet> = memScoped {
        val result = mutableListOf<LocalInterfaceSubnet>()
        val ifap = alloc<CPointer<ifaddrs>?>()
        if (getifaddrs(ifap.ptr) != 0) return@memScoped defaultIosHotspotFallback()
        try {
            var cur = ifap.value
            while (cur != null) {
                val ifa = cur.pointed
                val addr = ifa.ifa_addr
                if (addr != null && addr.pointed.sa_family.toInt() == AF_INET) {
                    val name = ifa.ifa_name?.toKString().orEmpty()
                    val sin = addr.reinterpret<sockaddr_in>()
                    val buf = allocArray<ByteVar>(INET_ADDRSTRLEN)
                    val ipPtr = inet_ntop(AF_INET, sin.pointed.sin_addr.ptr, buf, INET_ADDRSTRLEN.convert())
                    val ip = ipPtr?.toKString().orEmpty()
                    if (ip.isNotEmpty() && ip != "127.0.0.1") {
                        val prefix = if (ip.startsWith("172.20.10.")) 28 else 24
                        result += LocalInterfaceSubnet(
                            interfaceName = name,
                            ipAddress = ip,
                            prefixLength = prefix,
                            isLikelyHotspot = HotspotSubnetScanner.isHotspotInterfaceName(name) ||
                                HotspotSubnetScanner.isHotspotIpRange(ip)
                        )
                    }
                }
                cur = ifa.ifa_next
            }
        } finally {
            freeifaddrs(ifap.value)
        }
        if (result.none { it.ipAddress.startsWith("172.20.10.") }) {
            result += defaultIosHotspotFallback()
        }
        result.sortedByDescending { it.isLikelyHotspot }
    }

    private fun defaultIosHotspotFallback(): List<LocalInterfaceSubnet> = listOf(
        LocalInterfaceSubnet(
            interfaceName = "bridge100",
            ipAddress = "172.20.10.1",
            prefixLength = 28,
            isLikelyHotspot = true
        )
    )

    actual suspend fun readArpTableEntries(): List<ArpEntry> = emptyList()

    actual suspend fun sendUdpDiscoveryBroadcast(
        subnetBroadcastIps: List<String>,
        timeoutMs: Int
    ): List<Pair<String, String>> = emptyList()

    actual suspend fun probeTcpPort(ip: String, port: Int, timeoutMs: Int): Boolean = false
}
