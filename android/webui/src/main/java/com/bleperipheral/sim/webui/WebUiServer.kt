package com.bleperipheral.sim.webui

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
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
    private val onTextMessage: suspend (WebSocketSession, JSONObject) -> JSONObject,
    private val onBinaryMessage: (WebSocketSession, ByteArray) -> Unit,
    private val log: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val pluginsRoot = pluginsRoot.canonicalFile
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
        val host = LocalNetworkAddress.preferredIpv4() ?: return LOCAL_ACCESS_URL
        return "http://$host:$PORT/?token=$token"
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
                isPluginDocumentPath(request.path)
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
                serveStaticAsset(output, request.path)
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
                val response = runCatching { onTextMessage(session, message) }.getOrElse { error ->
                    errorResponse(
                        requestId = message.optString("requestId"),
                        message = error.message ?: error.javaClass.simpleName,
                    )
                }
                session.sendText(response)
            }

            WebSocketFrameCodec.OPCODE_BINARY -> {
                require(payload.size <= MAX_BINARY_MESSAGE_BYTES) { "WebSocket 二进制消息过大" }
                onBinaryMessage(session, payload)
            }
        }
    }

    private fun serveStaticAsset(output: OutputStream, path: String) {
        if (path.startsWith("/plugins/")) {
            servePluginAsset(output, path)
            return
        }

        val relativePath = when (path) {
            "/", "/index.html" -> "index.html"
            else -> path.removePrefix("/").takeIf(::isSafeAssetPath)
        }
        if (relativePath == null) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }

        val candidates = listOf(relativePath, "web/dist/$relativePath")
        val assetBytes = candidates.firstNotNullOfOrNull { candidate ->
            runCatching {
                appContext.assets.open(candidate).use { it.readBytes() }
            }.getOrNull()
        }
        if (assetBytes == null) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }

        writeHttpResponse(
            output,
            200,
            "OK",
            contentTypeFor(relativePath),
            assetBytes,
        )
    }

    private fun servePluginAsset(output: OutputStream, path: String) {
        val segments = path.removePrefix("/").split('/')
        if (segments.size < 2 || segments[0] != PLUGINS_ROUTE) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }
        val pluginId = segments[1].takeIf(::isSafePluginId)
        if (pluginId == null) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }

        val pluginDir = File(pluginsRoot, pluginId).canonicalFile
        if (!pluginDir.toPath().startsWith(pluginsRoot.toPath()) || !pluginDir.isDirectory) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }
        val webRoot = File(pluginDir, PLUGIN_WEB_ROOT).canonicalFile
        if (!webRoot.toPath().startsWith(pluginDir.toPath()) || !webRoot.isDirectory) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }

        val requested = segments.drop(2).filter(String::isNotBlank).joinToString("/")
        val relativePath = if (requested.isBlank()) pluginEntryPath(pluginDir) else requested
        if (relativePath == null || !isSafeAssetPath(relativePath)) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }
        val file = File(webRoot, relativePath).canonicalFile
        if (!file.toPath().startsWith(webRoot.toPath()) || !file.isFile) {
            writeHttpResponse(output, 404, "Not Found", "text/plain", "not found")
            return
        }

        writeHttpResponse(
            output,
            200,
            "OK",
            contentTypeFor(relativePath),
            file.readBytes(),
        )
    }

    private fun pluginEntryPath(pluginDir: File): String? = runCatching {
        val manifest = JSONObject(File(pluginDir, "plugin.json").readText(Charsets.UTF_8))
        manifest
            .getJSONObject("runtime")
            .optString("entry")
            .takeIf(::isSafeAssetPath)
    }.getOrNull()

    private fun isPluginDocumentPath(path: String): Boolean {
        if (!path.startsWith("/plugins/")) return false
        if (path.endsWith("/")) return true
        val segments = path.removePrefix("/").split('/')
        if (segments.size < 2 || !isSafePluginId(segments[1])) return false
        return segments.size == 2 || segments.last().endsWith(".html", ignoreCase = true)
    }

    private fun isSafePluginId(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*"))

    private fun isSafeAssetPath(path: String): Boolean =
        path.isNotBlank() &&
            '\\' !in path &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun contentTypeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "js", "mjs" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json", "map" -> "application/json; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        else -> "application/octet-stream"
    }

    private fun writeHttpResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: String,
    ) {
        writeHttpResponse(output, status, reason, contentType, body.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeHttpResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
    ) {
        val header = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: SAMEORIGIN\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        output.write(header)
        output.write(body)
        output.flush()
    }

    private fun readHttpHeader(input: BufferedInputStream): String? {
        val bytes = ByteArrayOutputStream()
        var matched = 0
        while (bytes.size() < MAX_HTTP_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return null
            bytes.write(value)
            matched = when {
                matched == 0 && value == '\r'.code -> 1
                matched == 1 && value == '\n'.code -> 2
                matched == 2 && value == '\r'.code -> 3
                matched == 3 && value == '\n'.code -> 4
                value == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                return bytes.toString(StandardCharsets.US_ASCII.name())
            }
        }
        error("HTTP 请求头过大")
    }

    private fun parseHttpRequest(header: String): HttpRequest? {
        val lines = header.split("\r\n")
        if (lines.isEmpty()) return null
        val requestLine = lines.first().split(" ").filter(String::isNotBlank)
        if (requestLine.size < 2) return null
        val target = requestLine[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        val headers = lines.drop(1)
            .mapNotNull { line ->
                val index = line.indexOf(':')
                if (index <= 0) null else {
                    line.substring(0, index).trim().lowercase() to
                        line.substring(index + 1).trim()
                }
            }
            .toMap()
        return HttpRequest(path, query, headers)
    }

    private fun appendFragment(target: ByteArrayOutputStream, payload: ByteArray) {
        require(target.size().toLong() + payload.size <= MAX_BINARY_MESSAGE_BYTES) {
            "WebSocket 消息过大"
        }
        target.write(payload)
    }

    private fun notifySessionCount() {
        onSessionCountChanged?.invoke(sessions.size)
    }

    private fun errorResponse(requestId: String = "", message: String): JSONObject = JSONObject()
        .put("type", "response")
        .put("requestId", requestId)
        .put("ok", false)
        .put("error", message)

    private data class HttpRequest(
        val path: String,
        val query: String,
        val headers: Map<String, String>,
    ) {
        fun tokenMatches(token: String): Boolean {
            val requestToken = query.split("&")
                .mapNotNull { part ->
                    val index = part.indexOf('=')
                    if (index <= 0) null else part.substring(0, index) to part.substring(index + 1)
                }
                .toMap()["token"]
            return requestToken == token
        }

        fun isWebSocketUpgrade(): Boolean =
            headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
    }

    companion object {
        private const val PORT = 43023
        const val LOCAL_ACCESS_URL = "http://127.0.0.1:$PORT/"

        private const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val PLUGINS_ROUTE = "plugins"
        private const val PLUGIN_WEB_ROOT = "web"
        private const val CONTROL_SUBPROTOCOL = "ble-peripheral.v1"
        private const val MAX_HTTP_HEADER_BYTES = 16 * 1024
        private const val MAX_TEXT_MESSAGE_BYTES = 1024 * 1024
        private const val MAX_BINARY_MESSAGE_BYTES = 16 * 1024 * 1024
    }
}

internal fun allowsTokenlessAccess(peerAddress: InetAddress, host: String?, origin: String?): Boolean {
    if (!peerAddress.isLoopbackAddress) return false
    // A forwarded connection can use a different port in the browser's Host header.
    val hostname = host?.substringBefore(':')?.lowercase()
    return (hostname == "127.0.0.1" || hostname == "localhost") &&
        (origin == null || origin.equals("http://$host", ignoreCase = true))
}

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
