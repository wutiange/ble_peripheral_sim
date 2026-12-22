package com.bleperipheral.sim.webui

import java.net.Inet4Address
import java.net.NetworkInterface

object LocalNetworkAddress {
    fun preferredIpv4(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") }
        for (networkInterface in interfaces) {
            val address = networkInterface.inetAddresses.toList().firstOrNull { candidate ->
                candidate is Inet4Address &&
                    !candidate.isLoopbackAddress &&
                    !candidate.isLinkLocalAddress &&
                    candidate.isSiteLocalAddress
            }
            if (address != null) return address.hostAddress
        }
        return null
    }
}
