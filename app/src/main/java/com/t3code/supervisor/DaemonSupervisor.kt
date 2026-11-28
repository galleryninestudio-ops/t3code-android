package com.t3code.supervisor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.app.NotificationCompat
import com.t3code.R
import com.t3code.cli.SecretStore
import com.t3code.diagnostics.DoctorChecks
import com.t3code.diagnostics.LogRedactor
import com.t3code.diagnostics.LogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

enum class TurnSubState {
    IDLE,
    EXECUTING,
    AWAITING_USER_INPUT,
    AWAITING_OAUTH,
}

sealed class ServerStatus {
    data object Stopped : ServerStatus()
    data object Starting : ServerStatus()
    data class Running(
        val serverPort: Int,
        val proxyPort: Int,
        val bridgePort: Int,
        val baseUrl: String,
    ) : ServerStatus()
    data class Failed(val error: String) : ServerStatus()
}

/**
 * Supervises the local `t3code` Node server, `ProviderProxy`, loopback `/open-url` OAuth bridge,
 * `CookieManager` session bootstrap, and `OrchestrationV2` wake-lock sub-states.
 */
class DaemonSupervisor(
    private val context: Context,
    private val logStore: LogStore,
    private val secretStore: SecretStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val guardian = ProcessGuardian(context, logStore)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow<ServerStatus>(ServerStatus.Stopped)
    val status: StateFlow<ServerStatus> = _status.asStateFlow()

    private val _staleGitLocks = MutableStateFlow<List<File>>(emptyList())
    val staleGitLocks: StateFlow<List<File>> = _staleGitLocks.asStateFlow()

    private val _phantomKillDetected = MutableStateFlow(false)
    val phantomKillDetected: StateFlow<Boolean> = _phantomKillDetected.asStateFlow()

    @Volatile
    var isAppForeground: Boolean = true

    private var serverProcess: Process? = null
    private var wsClient: WebSocket? = null
    private var openUrlServerSocket: ServerSocket? = null
    private var lastOpenUrlAtMs: Long = 0L

    var oneTimeToken: String = ""
        private set
    var bridgeToken: String = ""
        private set
    var providerProxy: ProviderProxy? = null
        private set

    fun activeSecretsForRedaction(): List<String> = buildList {
        addAll(secretStore.allSecretValues())
        if (oneTimeToken.isNotBlank()) add(oneTimeToken)
        if (bridgeToken.isNotBlank()) add(bridgeToken)
        providerProxy?.proxyAuthToken?.let { if (it.isNotBlank()) add(it) }
    }

    fun start() {
        if (_status.value is ServerStatus.Starting || _status.value is ServerStatus.Running) return
        _status.value = ServerStatus.Starting
        DaemonActionReceiver.onStopRequested = { stop() }
        DaemonForegroundService.start(context)

        scope.launch {
            try {
                guardian.cleanupOrphanedProcessGroup()
                guardian.checkLastProcessExitReason()?.let { exitInfo ->
                    logStore.append("server", "Previous process exit: $exitInfo")
                    if (exitInfo.contains("status=9") || exitInfo.contains("SIGKILL")) {
                        _phantomKillDetected.value = true
                    }
                }
                _staleGitLocks.value = guardian.scanStaleGitLocks()

                guardian.ensureAppServerExtracted()
                oneTimeToken = generateTokenHex(32)
                bridgeToken = generateTokenHex(32)
                val proxyToken = generateTokenHex(32)

                val proxy = ProviderProxy(secretStore, logStore, proxyToken).also {
                    it.start()
                    providerProxy = it
                }
                val bridgePort = startOpenUrlBridge()
                val serverPort = allocatePort()

                writeOpenUrlScript(bridgePort, bridgeToken)

                val prefix = File(context.filesDir, "usr")
                val nodeBin = File(prefix, "bin/node").absolutePath
                val entryBin = File(guardian.appServerDir, "dist/bin.mjs").absolutePath
                val baseDir = guardian.stateDir.apply { mkdirs() }.absolutePath
                val tokenFile = guardian.writeBootstrapTokenFile(
                    oneTimeToken = oneTimeToken,
                    port = serverPort,
                    t3Home = baseDir,
                    host = "127.0.0.1",
                )

                val args = listOf(
                    "--mode", "desktop",
                    "--host", "127.0.0.1",
                    "--port", serverPort.toString(),
                    "--base-dir", baseDir,
                    "--no-browser",
                )
                val cmd = guardian.buildLaunchCommand(nodeBin, entryBin, args, tokenFile)
                val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                val toolchainsBin = File(context.filesDir, "home/toolchains/bin").apply { mkdirs() }.absolutePath
                val bionicShims = File(context.filesDir, "home/toolchains/bionic-shims").apply { mkdirs() }.absolutePath
                pb.environment().apply {
                    put("PREFIX", prefix.absolutePath)
                    put("HOME", File(context.filesDir, "home").absolutePath)
                    put("TMPDIR", File(prefix, "tmp").apply { mkdirs() }.absolutePath)
                    put("PATH", "$toolchainsBin:${File(prefix, "bin").absolutePath}:$bionicShims:/system/bin")
                    put("LD_LIBRARY_PATH", File(prefix, "lib").absolutePath)
                    put("LD_PRELOAD", File(prefix, "lib/libtermux-exec.so").absolutePath)
                    put("T3CODE_ANDROID_DISABLE_SPEECH", "1")
                    put("T3CODE_ANDROID_DISABLE_BROWSER", "1")
                    put("T3CODE_ANDROID_NO_LAUNCHER_WATCH", "1")
                    put("MAKEFLAGS", "-j2")
                    put("CARGO_BUILD_JOBS", "2")
                    put("npm_config_jobs", "2")
                    put("UV_THREADPOOL_SIZE", "2")
                    put("T3CODE_OPEN_BRIDGE_URL", "http://127.0.0.1:$bridgePort/open-url")
                    put("T3CODE_OPEN_BRIDGE_TOKEN", bridgeToken)
                    put("BROWSER", File(prefix, "bin/t3code-open").absolutePath)
                    put("ANTHROPIC_BASE_URL", "http://127.0.0.1:${proxy.port}/p/anthropic")
                    put("ANTHROPIC_AUTH_TOKEN", proxyToken)
                    put("OPENAI_BASE_URL", "http://127.0.0.1:${proxy.port}/p/openai")
                    put("OPENAI_API_KEY", proxyToken)
                }

                val proc = pb.start()
                serverProcess = proc
                scope.launch {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        logStore.append("server", LogRedactor.redact(line, activeSecretsForRedaction()))
                    }
                }

                waitForServerReady(serverPort)
                val sessionCookie = bootstrapSessionCookie(serverPort, oneTimeToken)
                if (sessionCookie != null) {
                    syncCookieToWebView(serverPort, sessionCookie)
                    subscribeOrchestrationWs(serverPort, sessionCookie)
                }

                _status.value = ServerStatus.Running(
                    serverPort = serverPort,
                    proxyPort = proxy.port,
                    bridgePort = bridgePort,
                    baseUrl = "http://127.0.0.1:$serverPort/",
                )
            } catch (t: Throwable) {
                logStore.append("server", "Failed starting t3code server: ${t.message}")
                _status.value = ServerStatus.Failed(t.message ?: "Server launch failed")
            }
        }
    }

    fun stop() {
        runCatching { wsClient?.close(1000, "Stopping") }
        wsClient = null
        runCatching { serverProcess?.destroy() }
        serverProcess = null
        guardian.cleanupOrphanedProcessGroup()
        providerProxy?.stop()
        providerProxy = null
        runCatching { openUrlServerSocket?.close() }
        openUrlServerSocket = null
        _status.value = ServerStatus.Stopped
    }

    fun confirmDeleteStaleGitLocks() {
        _staleGitLocks.value.forEach { runCatching { it.delete() } }
        _staleGitLocks.value = emptyList()
    }

    fun dismissStaleGitLocks() {
        _staleGitLocks.value = emptyList()
    }

    private fun allocatePort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun waitForServerReady(port: Int) {
        val checks = DoctorChecks(context, logStore)
        repeat(120) {
            if (checks.verifyServerHealth(port).passed) return
            val proc = serverProcess
            if (proc != null && !proc.isAlive) {
                throw IllegalStateException("t3code server exited early with code ${proc.exitValue()}")
            }
            Thread.sleep(500)
        }
        throw IllegalStateException("t3code server on 127.0.0.1:$port did not respond in time")
    }

    private fun bootstrapSessionCookie(port: Int, token: String): String? {
        return runCatching {
            val body = JSONObject().put("credential", token).toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/api/auth/browser-session")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.headers("Set-Cookie").firstOrNull()
            }
        }.getOrNull()
    }

    private fun syncCookieToWebView(port: Int, setCookieHeader: String) {
        runCatching {
            val mgr = CookieManager.getInstance()
            mgr.setAcceptCookie(true)
            mgr.setCookie("http://127.0.0.1:$port/", setCookieHeader)
            mgr.flush()
        }
    }

    private fun subscribeOrchestrationWs(port: Int, cookie: String) {
        val req = Request.Builder()
            .url("ws://127.0.0.1:$port/ws")
            .header("Cookie", cookie.substringBefore(';'))
            .build()
        wsClient = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val state = classifyTurnSubState(text) ?: return
                val sessionId = extractSessionId(text) ?: "default"
                DaemonForegroundService.instance?.setTurnExecuting(
                    sessionId,
                    state == TurnSubState.EXECUTING,
                )
            }
        })
    }

    private fun startOpenUrlBridge(): Int {
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        openUrlServerSocket = socket
        val port = socket.localPort
        scope.launch {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                handleOpenUrlConnection(client)
            }
        }
        return port
    }

    private fun handleOpenUrlConnection(socket: Socket) {
        socket.use { sock ->
            val raw = BufferedInputStream(sock.getInputStream()).readNBytes(16 * 1024).toString(Charsets.UTF_8)
            val out = BufferedOutputStream(sock.getOutputStream())
            val parts = raw.split("\r\n\r\n", limit = 2)
            val headers = parts.getOrNull(0).orEmpty()
            val body = parts.getOrNull(1).orEmpty()
            val authorized = headers.lines().any {
                it.equals("Authorization: Bearer $bridgeToken", ignoreCase = true)
            }
            if (!authorized) {
                out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastOpenUrlAtMs < 1000L) {
                out.write("HTTP/1.1 429 Too Many Requests\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            val url = runCatching { JSONObject(body).optString("url") }.getOrDefault("")
            if (!isAllowedExternalUrl(url)) {
                out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".toByteArray())
                out.flush()
                return
            }
            lastOpenUrlAtMs = now
            openExternalUrl(url)
            out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
            out.flush()
        }
    }

    fun openExternalUrl(url: String) {
        if (!isAllowedExternalUrl(url)) return
        val uri = Uri.parse(url)
        if (isAppForeground) {
            runCatching {
                CustomTabsIntent.Builder().build().apply {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    launchUrl(context, uri)
                }
            }
        } else {
            postOAuthNotification(uri)
        }
    }

    private fun postOAuthNotification(uri: Uri) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(
                NotificationChannel("t3code_oauth", "Sign-In Prompts", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pi = PendingIntent.getActivity(
            context,
            2002,
            Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, "t3code_oauth")
            .setSmallIcon(R.drawable.ic_stat_daemon)
            .setContentTitle("Complete sign-in in browser")
            .setContentText(uri.host ?: "Tap to open sign-in URL")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify(2002, notif)
    }

    private fun writeOpenUrlScript(bridgePort: Int, token: String) {
        val prefix = File(context.filesDir, "usr")
        val binDir = File(prefix, "bin").apply { mkdirs() }
        val script = File(binDir, "t3code-open")
        val nodePath = File(prefix, "bin/node").absolutePath
        script.writeText(
            """
            |#!${File(prefix, "bin/sh").absolutePath}
            |URL="${'$'}1"
            |exec "$nodePath" -e 'fetch(process.env.T3CODE_OPEN_BRIDGE_URL,{method:"POST",headers:{"Content-Type":"application/json","Authorization":"Bearer "+process.env.T3CODE_OPEN_BRIDGE_TOKEN},body:JSON.stringify({url:process.argv[1]})}).catch(()=>process.exit(1))' "${'$'}URL"
            |""".trimMargin()
        )
        script.setExecutable(true, false)
        val xdg = File(binDir, "xdg-open")
        if (!xdg.exists()) {
            runCatching { android.system.Os.symlink(script.absolutePath, xdg.absolutePath) }
        }
    }

    companion object {
        private val HEX = "0123456789abcdef".toCharArray()

        fun generateTokenHex(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            SecureRandom().nextBytes(bytes)
            return buildString(byteCount * 2) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(HEX[v ushr 4])
                    append(HEX[v and 0x0F])
                }
            }
        }

        internal fun isAllowedExternalUrl(url: String): Boolean {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase()
            return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }

        internal fun classifyTurnSubState(wsPayload: String): TurnSubState? = when {
            wsPayload.contains("\"turn.started\"") || wsPayload.contains("\"executing\"") -> TurnSubState.EXECUTING
            wsPayload.contains("\"approval.requested\"") || wsPayload.contains("\"awaiting_input\"") -> TurnSubState.AWAITING_USER_INPUT
            wsPayload.contains("\"oauth.requested\"") -> TurnSubState.AWAITING_OAUTH
            wsPayload.contains("\"turn.completed\"") || wsPayload.contains("\"turn.failed\"") || wsPayload.contains("\"idle\"") -> TurnSubState.IDLE
            else -> null
        }

        private fun extractSessionId(wsPayload: String): String? =
            runCatching { JSONObject(wsPayload).optString("threadId").ifBlank { null } }.getOrNull()
    }
}
