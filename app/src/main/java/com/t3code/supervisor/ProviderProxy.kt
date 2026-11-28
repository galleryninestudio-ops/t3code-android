package com.t3code.supervisor

import com.t3code.cli.ProviderProtocol
import com.t3code.cli.SecretStore
import com.t3code.diagnostics.LogStore
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loopback HTTP forwarder bound to `127.0.0.1:<port>`.
 * Agents receive only `http://127.0.0.1:<port>/p/anthropic` or `/p/openai` plus [proxyAuthToken];
 * this proxy substitutes the active Keystore API key onto outbound HTTPS requests, blocks 30x
 * redirects so keys cannot leak off-origin, and streams `text/event-stream` SSE responses unbuffered.
 */
class ProviderProxy(
    private val secretStore: SecretStore,
    private val logStore: LogStore,
    val proxyAuthToken: String,
    private val upstreamClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()

    var port: Int = 0
        private set

    fun start(): Int {
        if (running.getAndSet(true)) return port
        val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        executor.execute {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
        logStore.append("server", "ProviderProxy listening on 127.0.0.1:$port")
        return port
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            val inp = BufferedInputStream(sock.getInputStream())
            val out = BufferedOutputStream(sock.getOutputStream())
            val parsed = parseHttpRequest(inp) ?: return
            val tokenValid = validateInboundAuth(parsed.headers, proxyAuthToken)
            if (!tokenValid) {
                writeSimpleResponse(out, 401, "Unauthorized")
                return
            }

            val route = resolveTargetRoute(parsed.path, secretStore)
            if (route == null) {
                writeSimpleResponse(out, 404, "No active custom provider configured")
                return
            }

            val targetUrl = route.baseUrl.trimEnd('/') + route.suffixPath
            val reqBuilder = Request.Builder().url(targetUrl)
            for ((k, v) in parsed.headers) {
                val lower = k.lowercase(Locale.US)
                if (lower in STRIPPED_HEADERS) continue
                reqBuilder.addHeader(k, v)
            }
            when (route.protocol) {
                ProviderProtocol.ANTHROPIC_COMPATIBLE -> reqBuilder.header("x-api-key", route.apiKey)
                ProviderProtocol.OPENAI_COMPATIBLE -> reqBuilder.header("Authorization", "Bearer ${route.apiKey}")
            }

            val contentType = parsed.headers.entries
                .firstOrNull { it.key.equals("content-type", ignoreCase = true) }
                ?.value?.toMediaTypeOrNull()
            val body = if (parsed.method in METHODS_WITH_BODY) {
                parsed.body.toRequestBody(contentType)
            } else {
                null
            }
            reqBuilder.method(parsed.method, body)

            try {
                upstreamClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code in 300..399) {
                        writeSimpleResponse(out, 502, "Blocked upstream redirect (${resp.code})")
                        return
                    }
                    val statusLine = "HTTP/1.1 ${resp.code} ${resp.message.ifEmpty { "OK" }}\r\n"
                    out.write(statusLine.toByteArray(Charsets.US_ASCII))
                    val isSse = resp.header("Content-Type")?.contains("text/event-stream", ignoreCase = true) == true
                    val respBody = resp.body
                    val contentLength = if (!isSse) respBody?.contentLength() ?: -1L else -1L
                    for ((name, value) in resp.headers) {
                        val lower = name.lowercase(Locale.US)
                        if (lower == "transfer-encoding" || lower == "connection" || (isSse && lower == "content-length")) continue
                        out.write("$name: $value\r\n".toByteArray(Charsets.US_ASCII))
                    }
                    if (isSse) {
                        out.write("Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        out.flush()
                        val stream = respBody?.byteStream()
                        if (stream != null) streamChunked(stream, out)
                    } else {
                        val bytes = respBody?.bytes() ?: ByteArray(0)
                        if (contentLength < 0) {
                            out.write("Content-Length: ${bytes.size}\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        out.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        out.write(bytes)
                        out.flush()
                    }
                }
            } catch (t: Throwable) {
                writeSimpleResponse(out, 502, "Upstream proxy error: ${t.message}")
            }
        }
    }

    private fun streamChunked(inp: InputStream, out: OutputStream) {
        val buf = ByteArray(4096)
        while (true) {
            val n = inp.read(buf)
            if (n <= 0) break
            out.write("${n.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(buf, 0, n)
            out.write("\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    internal data class ResolvedRoute(
        val protocol: ProviderProtocol,
        val baseUrl: String,
        val apiKey: String,
        val suffixPath: String,
    )

    private data class ParsedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private fun parseHttpRequest(inp: BufferedInputStream): ParsedRequest? {
        val headerBuf = StringBuilder()
        var prev = -1
        var newlineCount = 0
        while (true) {
            val b = inp.read()
            if (b < 0) return null
            headerBuf.append(b.toChar())
            if (b == '\n'.code) {
                if (prev == '\r'.code) newlineCount++ else newlineCount = 0
                if (headerBuf.endsWith("\r\n\r\n") || headerBuf.endsWith("\n\n")) break
            } else if (b != '\r'.code) {
                newlineCount = 0
            }
            prev = b
            if (headerBuf.length > 64 * 1024) return null
        }
        val lines = headerBuf.toString().split("\r\n", "\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val parts = lines[0].split(" ")
        if (parts.size < 2) return null
        val headers = linkedMapOf<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
        val contentLen = headers.entries.firstOrNull { it.key.equals("content-length", true) }
            ?.value?.toIntOrNull() ?: 0
        val body = ByteArray(contentLen)
        var off = 0
        while (off < contentLen) {
            val read = inp.read(body, off, contentLen - off)
            if (read <= 0) break
            off += read
        }
        return ParsedRequest(parts[0], parts[1], headers, body)
    }

    private fun writeSimpleResponse(out: OutputStream, status: Int, msg: String) {
        val body = msg.toByteArray(Charsets.UTF_8)
        val resp = "HTTP/1.1 $status Error\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(resp.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    companion object {
        private val METHODS_WITH_BODY = setOf("POST", "PUT", "PATCH")
        private val STRIPPED_HEADERS = setOf("host", "connection", "content-length", "x-api-key", "authorization")

        internal fun validateInboundAuth(headers: Map<String, String>, expectedToken: String): Boolean {
            val xApiKey = headers.entries.firstOrNull { it.key.equals("x-api-key", true) }?.value
            if (xApiKey == expectedToken) return true
            val auth = headers.entries.firstOrNull { it.key.equals("authorization", true) }?.value
            return auth == "Bearer $expectedToken"
        }

        internal fun resolveTargetRoute(path: String, secretStore: SecretStore): ResolvedRoute? {
            return when {
                path.startsWith("/p/anthropic") -> {
                    val active = secretStore.activeProvider(ProviderProtocol.ANTHROPIC_COMPATIBLE) ?: return null
                    ResolvedRoute(
                        protocol = active.protocol,
                        baseUrl = active.baseUrl,
                        apiKey = active.apiKey,
                        suffixPath = path.removePrefix("/p/anthropic").ifEmpty { "/" },
                    )
                }
                path.startsWith("/p/openai") -> {
                    val active = secretStore.activeProvider(ProviderProtocol.OPENAI_COMPATIBLE) ?: return null
                    ResolvedRoute(
                        protocol = active.protocol,
                        baseUrl = active.baseUrl,
                        apiKey = active.apiKey,
                        suffixPath = path.removePrefix("/p/openai").ifEmpty { "/" },
                    )
                }
                else -> null
            }
        }
    }
}
