package com.pockettv.launcher.remote

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class RemoteHttpServer(
    private val context: Context,
    private val preferredPort: Int = 8080,
    private val statusProvider: () -> JSONObject,
    private val onKeyCommand: (String) -> JSONObject,
    private val onCursorCommand: (Float, Float, Boolean) -> JSONObject,
    private val onLaunchPackage: (String) -> JSONObject,
    private val onCastUrl: (String) -> JSONObject
) {

    companion object {
        private const val TAG = "RemoteHttpServer"
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 64 * 1024
    }

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workerPool: ExecutorService = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(false)

    @Volatile
    var boundPort: Int = preferredPort
        private set

    private val cachedRemoteHtml: ByteArray by lazy {
        runCatching {
            context.assets.open("remote.html").use { it.readBytes() }
        }.getOrElse {
            "<html><body><h1>PocketTV Remote</h1><p>Missing remote.html asset.</p></body></html>"
                .toByteArray(StandardCharsets.UTF_8)
        }
    }

    fun start(): Int {
        if (running.getAndSet(true)) return boundPort

        var socket: ServerSocket? = null
        for (port in preferredPort..(preferredPort + 10)) {
            try {
                socket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", port), 64)
                }
                boundPort = port
                break
            } catch (e: Exception) {
                Log.w(TAG, "Port $port unavailable, trying next", e)
            }
        }

        if (socket == null) {
            running.set(false)
            throw IllegalStateException("Could not bind RemoteHttpServer to any port")
        }

        serverSocket = socket
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val client = socket.accept()
                    workerPool.execute { handleClient(client) }
                } catch (e: Exception) {
                    if (running.get()) {
                        Log.e(TAG, "Accept error", e)
                    }
                }
            }
        }, "PocketTV-HttpAccept").apply {
            isDaemon = true
            start()
        }

        Log.i(TAG, "RemoteHttpServer listening on 0.0.0.0:$boundPort")
        return boundPort
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        workerPool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.tcpNoDelay = true
                client.soTimeout = 10_000
                val input = BufferedInputStream(client.getInputStream())
                val output = client.getOutputStream()

                // Detect accidental HTTPS (TLS ClientHello starts with 0x16) from mobile browsers
                input.mark(2)
                val firstByte = input.read()
                if (firstByte == -1) return
                if (firstByte == 0x16) {
                    Log.w(TAG, "Rejected TLS/HTTPS request on HTTP port $boundPort")
                    return
                }
                input.reset()

                val request = readHttpRequest(input) ?: return
                val path = request.path.substringBefore("?")

                when {
                    request.method == "OPTIONS" -> {
                        writeResponse(output, 204, "No Content", "text/plain", ByteArray(0))
                    }
                    path == "/favicon.ico" || path.startsWith("/apple-touch-icon") -> {
                        writeResponse(output, 204, "No Content", "image/x-icon", ByteArray(0))
                    }
                    (request.method == "GET" || request.method == "HEAD") &&
                        (path == "/" || path == "/index.html" || path == "/remote") -> {
                        writeResponse(
                            output,
                            200,
                            "OK",
                            "text/html; charset=utf-8",
                            cachedRemoteHtml,
                            headOnly = request.method == "HEAD"
                        )
                    }
                    (request.method == "GET" || request.method == "HEAD") && path == "/api/ping" -> {
                        val payload = JSONObject().put("ok", true).put("port", boundPort)
                        writeJson(output, 200, payload, headOnly = request.method == "HEAD")
                    }
                    (request.method == "GET" || request.method == "HEAD") && path == "/api/status" -> {
                        val json = statusProvider()
                        writeJson(output, 200, json, headOnly = request.method == "HEAD")
                    }
                    request.method == "POST" && path == "/api/key" -> {
                        val body = parseJsonObject(request.body)
                        val key = body.optString("key", "").trim()
                        if (key.isEmpty()) {
                            writeJson(output, 400, JSONObject().put("ok", false).put("error", "Missing key"))
                        } else {
                            writeJson(output, 200, onKeyCommand(key))
                        }
                    }
                    request.method == "POST" && path == "/api/cursor" -> {
                        val body = parseJsonObject(request.body)
                        val dx = body.optDouble("dx", 0.0).toFloat()
                        val dy = body.optDouble("dy", 0.0).toFloat()
                        val click = body.optBoolean("click", false)
                        writeJson(output, 200, onCursorCommand(dx, dy, click))
                    }
                    request.method == "POST" && path == "/api/launch" -> {
                        val body = parseJsonObject(request.body)
                        val pkg = body.optString("package", "").trim()
                        if (pkg.isEmpty()) {
                            writeJson(output, 400, JSONObject().put("ok", false).put("error", "Missing package"))
                        } else {
                            writeJson(output, 200, onLaunchPackage(pkg))
                        }
                    }
                    request.method == "POST" && path == "/api/cast" -> {
                        val body = parseJsonObject(request.body)
                        val url = body.optString("url", "").trim()
                        if (url.isEmpty()) {
                            writeJson(output, 400, JSONObject().put("ok", false).put("error", "Missing url"))
                        } else {
                            writeJson(output, 200, onCastUrl(url))
                        }
                    }
                    else -> {
                        writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found"))
                    }
                }

                // Graceful FIN so mobile browsers do not see TCP RST
                runCatching { output.flush() }
                runCatching { client.shutdownOutput() }
            } catch (e: Exception) {
                Log.d(TAG, "Client handling ended: ${e.message}")
            }
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun readHttpRequest(input: InputStream): HttpRequest? {
        val headerBuffer = ByteArrayOutputStream()
        var matched = 0
        var total = 0

        while (total < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            headerBuffer.write(b)
            total++

            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }

        val headerText = headerBuffer.toString(StandardCharsets.ISO_8859_1.name())
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) return null

        val requestLineParts = lines[0].split(" ")
        if (requestLineParts.size < 2) return null
        val method = requestLineParts[0].uppercase()
        val path = requestLineParts[1]

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] =
                    line.substring(colon + 1).trim()
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
        val bodyBytes = ByteArray(contentLength)
        var readSoFar = 0
        while (readSoFar < contentLength) {
            val count = input.read(bodyBytes, readSoFar, contentLength - readSoFar)
            if (count == -1) break
            readSoFar += count
        }

        val body = String(bodyBytes, 0, readSoFar, StandardCharsets.UTF_8)
        return HttpRequest(method, path, headers, body)
    }

    private fun parseJsonObject(raw: String): JSONObject {
        return runCatching {
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }.getOrElse { JSONObject() }
    }

    private fun writeJson(output: OutputStream, status: Int, json: JSONObject, headOnly: Boolean = false) {
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        writeResponse(output, status, statusText, "application/json; charset=utf-8", bytes, headOnly)
    }

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        statusText: String,
        contentType: String,
        body: ByteArray,
        headOnly: Boolean = false
    ) {
        val headers = buildString {
            append("HTTP/1.1 $status $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type\r\n")
            append("Cache-Control: no-store, no-cache\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
        if (!headOnly && body.isNotEmpty()) {
            output.write(body)
        }
        output.flush()
    }
}
