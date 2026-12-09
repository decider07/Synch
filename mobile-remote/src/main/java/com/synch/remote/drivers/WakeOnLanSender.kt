package com.synch.remote.drivers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object WakeOnLanSender {

    fun parseMacAddress(mac: String): ByteArray {
        val cleaned = mac.trim()
        val parts = cleaned.split(':', '-')
        require(parts.size == 6 && parts.all { it.length == 2 }) {
            "Invalid MAC address: $mac"
        }
        return ByteArray(6) { idx ->
            parts[idx].toIntOrNull(16)?.toByte()
                ?: throw IllegalArgumentException("Invalid hex byte in MAC: ${parts[idx]}")
        }
    }

    fun buildMagicPacket(macBytes: ByteArray): ByteArray {
        require(macBytes.size == 6) { "MAC must be 6 bytes" }
        val packet = ByteArray(6 + 16 * 6) // 102 bytes
        for (i in 0 until 6) {
            packet[i] = 0xFF.toByte()
        }
        for (rep in 0 until 16) {
            val offset = 6 + rep * 6
            System.arraycopy(macBytes, 0, packet, offset, 6)
        }
        return packet
    }

    fun getSubnetBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    val broadcast = addr.broadcast
                    if (broadcast is Inet4Address) {
                        result += broadcast
                    } else if (addr.address is Inet4Address) {
                        val ipBytes = addr.address.address
                        val prefix = addr.networkPrefixLength.toInt().coerceIn(8, 32)
                        val ipInt = ((ipBytes[0].toInt() and 0xFF) shl 24) or
                            ((ipBytes[1].toInt() and 0xFF) shl 16) or
                            ((ipBytes[2].toInt() and 0xFF) shl 8) or
                            (ipBytes[3].toInt() and 0xFF)
                        val mask = -1 shl (32 - prefix)
                        val bcastInt = ipInt or mask.inv()
                        val bcastBytes = byteArrayOf(
                            ((bcastInt ushr 24) and 0xFF).toByte(),
                            ((bcastInt ushr 16) and 0xFF).toByte(),
                            ((bcastInt ushr 8) and 0xFF).toByte(),
                            (bcastInt and 0xFF).toByte()
                        )
                        result += InetAddress.getByAddress(bcastBytes)
                    }
                }
            }
        }
        runCatching { result += InetAddress.getByName("255.255.255.255") }
        return result.toList()
    }

    suspend fun sendWakeOnLan(macAddress: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val macBytes = parseMacAddress(macAddress)
            val magicPacket = buildMagicPacket(macBytes)
            val targets = getSubnetBroadcastAddresses()
            val ports = intArrayOf(9, 7)

            DatagramSocket().use { socket ->
                socket.broadcast = true
                repeat(3) { burstIdx ->
                    for (addr in targets) {
                        for (port in ports) {
                            runCatching {
                                socket.send(DatagramPacket(magicPacket, magicPacket.size, addr, port))
                            }
                        }
                    }
                    if (burstIdx < 2) delay(150)
                }
            }
        }
    }
}
