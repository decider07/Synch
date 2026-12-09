package com.synch.remote.shared.discovery

expect class PlatformNetworkProbe() {
    suspend fun listHotspotAndLanSubnets(): List<LocalInterfaceSubnet>
    suspend fun readArpTableEntries(): List<ArpEntry>
    suspend fun sendUdpDiscoveryBroadcast(subnetBroadcastIps: List<String>, timeoutMs: Int = 900): List<Pair<String, String>>
    suspend fun probeTcpPort(ip: String, port: Int, timeoutMs: Int = 350): Boolean
}
