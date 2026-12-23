package com.bleperipheral.sim.webui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlProtocolMessagesTest {

    @Test
    fun `builds success response envelope`() {
        val response = successResponse("request-1")

        assertEquals("response", response.getString("type"))
        assertEquals("request-1", response.getString("requestId"))
        assertTrue(response.getBoolean("ok"))
    }

    @Test
    fun `builds error response envelope`() {
        val response = errorResponse("request-2", "failed")

        assertEquals("response", response.getString("type"))
        assertEquals("request-2", response.getString("requestId"))
        assertFalse(response.getBoolean("ok"))
        assertEquals("failed", response.getString("error"))
    }
}
