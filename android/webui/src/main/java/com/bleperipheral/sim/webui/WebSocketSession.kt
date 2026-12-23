package com.bleperipheral.sim.webui

import java.io.DataInputStream
import java.io.OutputStream
import java.net.Socket
import org.json.JSONObject

class WebSocketSession(
    val id: String,
    val socket: Socket,
    internal val input: DataInputStream,
    private val output: OutputStream,
    private val log: (String) -> Unit,
) {
    private val sendLock = Any()

    @Volatile
    var isOpen: Boolean = true
        private set

    fun sendText(message: JSONObject): Boolean =
        sendFrame(WebSocketFrameCodec.OPCODE_TEXT, message.toString().toByteArray(Charsets.UTF_8))

    internal fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
        if (!isOpen) {
            log("[WS] send skipped id=$id opcode=$opcode bytes=${payload.size} reason=session-closed")
            return false
        }
        return synchronized(sendLock) {
            runCatching {
                WebSocketFrameCodec.write(output, opcode, payload)
                true
            }.getOrElse { error ->
                log(
                    "[WS] send failed id=$id opcode=$opcode bytes=${payload.size} " +
                        "error=${error.javaClass.simpleName}:${error.message}",
                )
                close("send-failed:${error.javaClass.simpleName}")
                false
            }
        }
    }

    fun close(reason: String = "local-close") {
        if (!isOpen) return
        log("[WS] close requested id=$id reason=$reason")
        isOpen = false
        synchronized(sendLock) {
            runCatching {
                WebSocketFrameCodec.write(output, WebSocketFrameCodec.OPCODE_CLOSE, ByteArray(0))
            }
            runCatching { socket.close() }
        }
    }
}
