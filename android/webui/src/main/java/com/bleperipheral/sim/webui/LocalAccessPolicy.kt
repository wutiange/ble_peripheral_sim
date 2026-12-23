package com.bleperipheral.sim.webui

import java.net.InetAddress

internal fun allowsTokenlessAccess(peerAddress: InetAddress, host: String?, origin: String?): Boolean {
    if (!peerAddress.isLoopbackAddress) return false
    // A forwarded connection can use a different port in the browser's Host header.
    val hostname = host?.substringBefore(':')?.lowercase()
    return (hostname == "127.0.0.1" || hostname == "localhost") &&
        (origin == null || origin.equals("http://$host", ignoreCase = true))
}
