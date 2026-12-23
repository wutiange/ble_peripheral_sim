package com.bleperipheral.sim.webui

import org.junit.Assert.assertEquals
import org.junit.Test

class WebUiServerUrlTest {
    @Test
    fun `builds tokenized loopback access url`() {
        assertEquals(
            "http://127.0.0.1:43023/?token=abc123",
            WebUiServer.localAccessUrl("abc123"),
        )
    }
}
