package com.bleperipheral.sim.webui

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

internal const val MAX_HTTP_HEADER_BYTES = 16 * 1024

internal data class HttpRequest(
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

internal fun readHttpHeader(input: BufferedInputStream): String? {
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

internal fun parseHttpRequest(header: String): HttpRequest? {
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

internal fun writeHttpResponse(
    output: OutputStream,
    status: Int,
    reason: String,
    contentType: String,
    body: String,
) {
    writeHttpResponse(output, status, reason, contentType, body.toByteArray(StandardCharsets.UTF_8))
}

internal fun writeHttpResponse(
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
