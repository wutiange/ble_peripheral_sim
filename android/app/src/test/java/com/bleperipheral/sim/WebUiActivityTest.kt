package com.bleperipheral.sim

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebUiActivityTest {
    @Test
    fun `accepts only loopback web ui urls`() {
        assertTrue(isAllowedWebUiUrl("http://127.0.0.1:43023/?token=abc"))
        assertFalse(isAllowedWebUiUrl("http://192.168.1.20:43023/?token=abc"))
        assertFalse(isAllowedWebUiUrl("https://127.0.0.1:43023/?token=abc"))
        assertFalse(isAllowedWebUiUrl("http://127.0.0.1:43024/?token=abc"))
        assertFalse(isAllowedWebUiUrl("not a url"))
    }
}
