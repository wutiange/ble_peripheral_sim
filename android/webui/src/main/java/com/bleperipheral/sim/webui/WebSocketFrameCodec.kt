package com.bleperipheral.sim.webui

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

data class WebSocketFrame(
    val fin: Boolean,
    val opcode: Int,
    val payload: ByteArray,
)

object WebSocketFrameCodec {
    const val OPCODE_CONTINUATION = 0x0
    const val OPCODE_TEXT = 0x1
    const val OPCODE_BINARY = 0x2
    const val OPCODE_CLOSE = 0x8
    const val OPCODE_PING = 0x9
    const val OPCODE_PONG = 0xA

    private const val MAX_FRAME_BYTES = 16 * 1024 * 1024

    fun read(input: InputStream): WebSocketFrame? {
        val first = input.read()
        if (first < 0) return null
        val second = input.read()
        if (second < 0) throw EOFException("WebSocket frame truncated")
        val fin = first and 0x80 != 0
        val opcode = first and 0x0F
        val masked = second and 0x80 != 0
        require(masked) { "Client WebSocket frames must be masked" }

        var length = (second and 0x7F).toLong()
        if (length == 126L) {
            length = readUnsigned(input, 2)
        } else if (length == 127L) {
            length = readUnsigned(input, 8)
        }
        require(length in 0..MAX_FRAME_BYTES.toLong()) { "WebSocket frame too large" }

        val mask = ByteArray(4).also { input.readFully(it) }
        val payload = ByteArray(length.toInt()).also { input.readFully(it) }
        for (index in payload.indices) {
            payload[index] = (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
        }
        return WebSocketFrame(fin = fin, opcode = opcode, payload = payload)
    }

    fun write(output: OutputStream, opcode: Int, payload: ByteArray) {
        output.write(0x80 or (opcode and 0x0F))
        when {
            payload.size <= 125 -> output.write(payload.size)
            payload.size <= 0xFFFF -> {
                output.write(126)
                output.write((payload.size ushr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }

            else -> {
                output.write(127)
                for (shift in 56 downTo 0 step 8) {
                    output.write(((payload.size.toLong() ushr shift) and 0xFF).toInt())
                }
            }
        }
        output.write(payload)
        output.flush()
    }

    private fun readUnsigned(input: InputStream, bytes: Int): Long {
        var result = 0L
        repeat(bytes) {
            val value = input.read()
            if (value < 0) throw EOFException("WebSocket length truncated")
            result = (result shl 8) or value.toLong()
        }
        return result
    }

    private fun InputStream.readFully(buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = read(buffer, offset, buffer.size - offset)
            if (read < 0) throw EOFException("WebSocket payload truncated")
            offset += read
        }
    }
}
