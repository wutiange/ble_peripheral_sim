package com.bleperipheral.sim.webui

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSocketFrameCodecTest {

    @Test
    fun `decodes masked text frame from browser`() {
        val payload = "hello".toByteArray()
        val mask = byteArrayOf(1, 2, 3, 4)
        val frame = ByteArrayOutputStream().apply {
            write(0x81)
            write(0x80 or payload.size)
            write(mask)
            payload.forEachIndexed { index, byte ->
                write(byte.toInt() xor mask[index % 4].toInt())
            }
        }.toByteArray()

        val decoded = WebSocketFrameCodec.read(ByteArrayInputStream(frame))!!

        assertTrue(decoded.fin)
        assertEquals(WebSocketFrameCodec.OPCODE_TEXT, decoded.opcode)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun `encodes unmasked server text frame`() {
        val output = ByteArrayOutputStream()

        WebSocketFrameCodec.write(
            output,
            WebSocketFrameCodec.OPCODE_TEXT,
            "ok".toByteArray(),
        )

        assertArrayEquals(
            byteArrayOf(0x81.toByte(), 0x02, 'o'.code.toByte(), 'k'.code.toByte()),
            output.toByteArray(),
        )
    }
}
