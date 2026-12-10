package com.example.p2p

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object NetworkAddressHelper {

    fun getLocalIpv4Address(): String {
        val candidates = mutableListOf<Pair<Int, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback || nif.isPointToPoint && !nif.name.startsWith("tun")) {
                    continue
                }
                val addresses = nif.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        val priority = when {
                            nif.name.startsWith("wlan") -> 0
                            nif.name.startsWith("ap") -> 1
                            nif.name.startsWith("eth") -> 2
                            nif.name.startsWith("tun") -> 3
                            else -> 4
                        }
                        candidates.add(priority to host)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
    }

    fun getBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (interfaceAddress in nif.interfaceAddresses) {
                    val broadcast = interfaceAddress.broadcast
                    if (broadcast != null && broadcast is Inet4Address) {
                        result.add(broadcast)
                    }
                }
            }
        }
        runCatching {
            result.add(InetAddress.getByName("255.255.255.255"))
        }
        return result.toList()
    }
}
