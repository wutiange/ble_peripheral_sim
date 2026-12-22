package com.bleperipheral.sim.webui

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAccessTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun `allows opening the local console without an origin header`() {
        assertTrue(allowsTokenlessAccess(loopback, "127.0.0.1:43023", origin = null))
    }

    @Test
    fun `allows a same-origin connection on a forwarded port`() {
        assertTrue(allowsTokenlessAccess(loopback, "localhost:43024", "http://localhost:43024"))
    }

    @Test
    fun `requires a token for LAN peers even when the host header names loopback`() {
        val lanPeer = InetAddress.getByName("192.168.1.20")
        assertFalse(allowsTokenlessAccess(lanPeer, "127.0.0.1:43023", origin = null))
    }

    @Test
    fun `requires a token when host is missing or names another site`() {
        assertFalse(allowsTokenlessAccess(loopback, host = null, origin = null))
        assertFalse(allowsTokenlessAccess(loopback, "example.test:43023", "http://example.test:43023"))
    }

    @Test
    fun `requires a token when a browser connects from another origin`() {
        assertFalse(allowsTokenlessAccess(loopback, "127.0.0.1:43023", "http://example.test"))
        assertFalse(allowsTokenlessAccess(loopback, "127.0.0.1:43023", "http://127.0.0.1:43024"))
    }
}
