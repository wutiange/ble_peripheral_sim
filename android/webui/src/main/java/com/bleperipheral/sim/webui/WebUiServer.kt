package com.bleperipheral.sim.webui

import android.content.Context
import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Serves the bundled web UI and a `ble-peripheral.v1` WebSocket endpoint on the LAN. */
class WebUiServer(
    context: Context,
    private val token: String,
    pluginsRoot: File,
    private val onTextMessage: suspend (String, JSONObject) -> JSONObject,
    private val onBinaryMessage: (String, ByteArray) -> Unit,
    private val log: (String) -> Unit,
) {
    private val assets = WebAssetHandler(context, pluginsRoot)
    private val sessions = Collections.newSetFromMap(ConcurrentHashMap<WebSocketSession, Boolean>())
    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var broadcastJob: Job? = null
    private val broadcastQueue = Channel<JSONObject>(Channel.UNLIMITED)

    var onSessionCountChanged: ((Int) -> Unit)? = null
    var onSessionClosed: ((String) -> Unit)? = null

    val sessionCount: Int get() = sessions.size

    fun start(): Boolean {
        if (serverSocket != null) return true
        return runCatching {
            val socket = ServerSocket(PORT, 16, InetAddress.getByName("0.0.0.0"))
            val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            serverSocket = socket
            broadcastJob = activeScope.launch {
                for (event in broadcastQueue) {
                    sendBroadcast(event)
                }
            }
            acceptJob = activeScope.launch {
                while (isActive) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch { handleClient(client) }
                }
            }
            log("Web UI 已启动，端口：${socket.localPort}")
            true
        }.onFailure { error ->
            log("Web UI 启动失败（端口 $PORT）：${error.message}")
            stop()
        }.getOrDefault(false)
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        broadcastJob?.cancel()
        broadcastJob = null
        while (broadcastQueue.tryReceive().isSuccess) {
            // Drop queued events after the server has stopped.
        }
        sessions.toList().forEach { it.close("server-stop") }
        sessions.clear()
        scope?.cancel()
        scope = null
        onSessionCountChanged?.invoke(0)
    }

    fun accessUrl(): String? {
        if (serverSocket == null) return null
        val host = LocalNetworkAddress.preferredIpv4() ?: LOOPBACK_HOST
        return "http://$host:$PORT/?token=$token"
    }

    /** Tokenized loopback URL used by the in-app WebView. */
    fun localAccessUrl(): String? {
        if (serverSocket == null) return null
        return localAccessUrl(token)
    }

    fun broadcast(event: JSONObject) {
        if (scope != null) broadcastQueue.trySend(event)
    }

    private fun sendBroadcast(event: JSONObject) {
        sessions.toList().forEach { session ->
            if (!session.sendText(event)) {
                log("[WS] broadcast failed id=${session.id} event=${event.optString("event")}")
                sessions.remove(session)
                session.close("broadcast-send-failed")
                notifySessionCount()
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val header = readHttpHeader(input) ?: return
            val request = parseHttpRequest(header) ?: return

            val isWebSocket = request.isWebSocketUpgrade()
            val protectedRoute = isWebSocket ||
                request.path == "/" ||
                request.path == "/index.html" ||
                assets.isProtectedDocument(request.path)
            if (
                protectedRoute &&
                !allowsTokenlessAccess(socket.inetAddress, request.headers["host"], request.headers["origin"]) &&
                !request.tokenMatches(token)
            ) {
                writeHttpResponse(output, 401, "Unauthorized", "text/plain", "invalid token")
                return
            }

            if (isWebSocket) {
                upgradeWebSocket(socket, input, output, request)
            } else {
                val asset = assets.resolve(request.path)
                if (asset == null) {
                    writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
                } else {
                    writeHttpResponse(output, 200, "OK", asset.contentType, asset.body)
                }
            }
        } catch (error: Throwable) {
            if (socket.isConnected && !socket.isClosed) {
                log("Web 客户端异常：${error.message ?: error.javaClass.simpleName}")
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private suspend fun upgradeWebSocket(
        socket: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        request: HttpRequest,
    ) {
        val key = request.headers["sec-websocket-key"]
            ?: run {
                writeHttpResponse(output, 400, "Bad Request", "text/plain", "missing websocket key")
                return
            }
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest((key + WEBSOCKET_GUID).toByteArray(StandardCharsets.US_ASCII)),
            Base64.NO_WRAP,
        )
        val response = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: $accept\r\n")
            if (request.headers["sec-websocket-protocol"]?.split(",")
                    ?.map(String::trim)
                    ?.contains(CONTROL_SUBPROTOCOL) == true
            ) {
                append("Sec-WebSocket-Protocol: $CONTROL_SUBPROTOCOL\r\n")
            }
            append("\r\n")
        }
        output.write(response.toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        val session = WebSocketSession(
            id = UUID.randomUUID().toString(),
            socket = socket,
            input = DataInputStream(input),
            output = output,
            log = { message -> log(message) },
        )
        sessions.add(session)
        log("[WS] session opened id=${session.id}")
        notifySessionCount()
        var closeReason = "unknown"
        try {
            closeReason = readWebSocketLoop(session)
        } catch (error: Throwable) {
            closeReason = "error:${error.javaClass.simpleName}:${error.message}"
            throw error
        } finally {
            sessions.remove(session)
            log("[WS] session closed id=${session.id} reason=$closeReason")
            onSessionClosed?.invoke(session.id)
            notifySessionCount()
        }
    }

    private suspend fun readWebSocketLoop(session: WebSocketSession): String {
        var fragmentedOpcode: Int? = null
        var fragments = ByteArrayOutputStream()
        while (session.isOpen) {
            val frame = WebSocketFrameCodec.read(session.input) ?: return "eof"
            when (frame.opcode) {
                WebSocketFrameCodec.OPCODE_CONTINUATION -> {
                    val opcode = fragmentedOpcode ?: continue
                    appendFragment(fragments, frame.payload)
                    if (frame.fin) {
                        dispatchMessage(session, opcode, fragments.toByteArray())
                        fragments = ByteArrayOutputStream()
                        fragmentedOpcode = null
                    }
                }

                WebSocketFrameCodec.OPCODE_TEXT,
                WebSocketFrameCodec.OPCODE_BINARY,
                -> {
                    if (frame.fin) {
                        dispatchMessage(session, frame.opcode, frame.payload)
                    } else {
                        fragmentedOpcode = frame.opcode
                        fragments = ByteArrayOutputStream().also { appendFragment(it, frame.payload) }
                    }
                }

                WebSocketFrameCodec.OPCODE_PING -> session.sendFrame(
                    WebSocketFrameCodec.OPCODE_PONG,
                    frame.payload,
                )

                WebSocketFrameCodec.OPCODE_CLOSE -> {
                    session.sendFrame(WebSocketFrameCodec.OPCODE_CLOSE, ByteArray(0))
                    return "client-close"
                }
            }
        }
        return "session-not-open"
    }

    private suspend fun dispatchMessage(
        session: WebSocketSession,
        opcode: Int,
        payload: ByteArray,
    ) {
        when (opcode) {
            WebSocketFrameCodec.OPCODE_TEXT -> {
                require(payload.size <= MAX_TEXT_MESSAGE_BYTES) { "WebSocket 文本消息过大" }
                val message = runCatching {
                    JSONObject(String(payload, StandardCharsets.UTF_8))
                }.getOrElse { error ->
                    session.sendText(errorResponse("invalid_json", error.message ?: "invalid JSON"))
                    return
                }
                val response = runCatching {
                    onTextMessage(session.id, message)
                }.getOrElse { error ->
                    errorResponse(
                        requestId = message.optString("requestId"),
                        message = error.message ?: error.javaClass.simpleName,
                    )
                }
                session.sendText(response)
            }

            WebSocketFrameCodec.OPCODE_BINARY -> {
                onBinaryMessage(session.id, payload)
            }
        }
    }

    private fun appendFragment(target: ByteArrayOutputStream, payload: ByteArray) {
        require(target.size().toLong() + payload.size <= WebSocketLimits.MAX_MESSAGE_BYTES) {
            "WebSocket 消息过大"
        }
        target.write(payload)
    }

    private fun notifySessionCount() {
        onSessionCountChanged?.invoke(sessions.size)
    }

    companion object {
        const val PORT = 43023
        private const val LOOPBACK_HOST = "127.0.0.1"
        internal fun localAccessUrl(token: String): String =
            "http://$LOOPBACK_HOST:$PORT/?token=$token"

        private const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val CONTROL_SUBPROTOCOL = "ble-peripheral.v1"
        private const val MAX_TEXT_MESSAGE_BYTES = 1024 * 1024
    }
}
