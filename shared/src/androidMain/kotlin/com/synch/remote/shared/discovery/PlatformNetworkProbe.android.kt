package com.synch.remote.shared.discovery

import com.synch.remote.shared.protocol.CytvConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException

actual class PlatformNetworkProbe actual constructor() {

    actual suspend fun listHotspotAndLanSubnets(): List<LocalInterfaceSubnet> = withContext(Dispatchers.IO) {
        val result = mutableListOf<LocalInterfaceSubnet>()
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (addr in iface.interfaceAddresses) {
                val inet = addr.address as? Inet4Address ?: continue
                val hostIp = inet.hostAddress ?: continue
                val prefix = addr.networkPrefixLength.toInt().coerceIn(8, 32)
                val likelyHotspot = HotspotSubnetScanner.isHotspotInterfaceName(iface.name) ||
                    HotspotSubnetScanner.isHotspotIpRange(hostIp)
                result += LocalInterfaceSubnet(
                    interfaceName = iface.name,
                    ipAddress = hostIp,
                    prefixLength = prefix,
                    isLikelyHotspot = likelyHotspot
                )
            }
        }
        result.sortedByDescending { it.isLikelyHotspot }
    }

    actual suspend fun readArpTableEntries(): List<ArpEntry> = withContext(Dispatchers.IO) {
        val arpFile = File("/proc/net/arp")
        if (!arpFile.exists() || !arpFile.canRead()) return@withContext emptyList()
        val text = runCatching { arpFile.readText() }.getOrNull() ?: return@withContext emptyList()
        HotspotSubnetScanner.parseProcNetArp(text)
    }

    actual suspend fun sendUdpDiscoveryBroadcast(
        subnetBroadcastIps: List<String>,
        timeoutMs: Int
    ): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val responses = mutableListOf<Pair<String, String>>()
        val targets = (subnetBroadcastIps + "255.255.255.255").distinct()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = timeoutMs
            val payload = CytvConstants.UDP_DISCOVERY_MAGIC.encodeToByteArray()
            for (ip in targets) {
                runCatching {
                    val pkt = DatagramPacket(payload, payload.size, InetAddress.getByName(ip), CytvConstants.RECEIVER_PORT)
                    socket.send(pkt)
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val msg = resp.data.decodeToString(0, resp.length)
                    responses += resp.address.hostAddress.orEmpty() to msg
                } catch (_: SocketTimeoutException) {
                    break
                } catch (_: Throwable) {
                    break
                }
            }
        }
        responses
    }

    actual suspend fun probeTcpPort(ip: String, port: Int, timeoutMs: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }
}
