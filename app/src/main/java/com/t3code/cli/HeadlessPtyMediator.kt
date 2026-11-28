package com.t3code.cli

import android.content.Context
import com.t3code.diagnostics.LogRedactor
import com.t3code.diagnostics.LogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class PendingStdinPrompt(
    val promptLine: String,
)

data class PendingDeviceCode(
    val code: String,
    val url: String?,
)

/**
 * Executes Kotlin-owned CLI setup/login subprocesses under a real OS PTY (`script -q -c ...`)
 * so interactive installers avoid 4 KB block buffering and `/dev/tty` deadlocks.
 */
class HeadlessPtyMediator(
    private val context: Context,
    private val logStore: LogStore,
    private val onOAuthUrl: (String) -> Unit,
    private val secretsProvider: () -> Collection<String>,
) {
    private val _pendingPrompt = MutableStateFlow<PendingStdinPrompt?>(null)
    val pendingPrompt: StateFlow<PendingStdinPrompt?> = _pendingPrompt.asStateFlow()

    private val _pendingDeviceCode = MutableStateFlow<PendingDeviceCode?>(null)
    val pendingDeviceCode: StateFlow<PendingDeviceCode?> = _pendingDeviceCode.asStateFlow()

    @Volatile
    private var activeWriter: BufferedWriter? = null

    suspend fun runCommand(
        shellCommand: String,
        oauthRegex: Regex? = DEFAULT_OAUTH_REGEX,
        deviceCodeRegex: Regex? = DEFAULT_DEVICE_CODE_REGEX,
    ): Result<Int> = withContext(Dispatchers.IO) {
        val prefix = File(context.filesDir, "usr")
        val scriptBin = File(prefix, "bin/script")
        val bashBin = File(prefix, "bin/bash").absolutePath
        val cmd = if (scriptBin.exists()) {
            listOf(scriptBin.absolutePath, "-q", "-c", shellCommand, "/dev/null")
        } else {
            listOf(bashBin, "-lc", shellCommand)
        }
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment().apply {
            put("PREFIX", prefix.absolutePath)
            put("HOME", File(context.filesDir, "home").absolutePath)
            put("TERM", "xterm-256color")
            put("PATH", "${File(context.filesDir, "home/toolchains/bin").absolutePath}:${File(prefix, "bin").absolutePath}:/system/bin")
            put("LD_LIBRARY_PATH", File(prefix, "lib").absolutePath)
            put("LD_PRELOAD", File(prefix, "lib/libtermux-exec.so").absolutePath)
        }

        return@withContext try {
            val proc = pb.start()
            activeWriter = BufferedWriter(OutputStreamWriter(proc.outputStream))
            var lastOutputAt = System.currentTimeMillis()
            var lastDetectedUrl: String? = null

            val readerThread = Thread {
                val reader = proc.inputStream.bufferedReader()
                while (true) {
                    val rawLine = reader.readLine() ?: break
                    val line = stripAnsi(rawLine)
                    lastOutputAt = System.currentTimeMillis()
                    logStore.append("cli", LogRedactor.redact(line, secretsProvider()))

                    val url = oauthRegex?.find(line)?.value
                    if (url != null && url != lastDetectedUrl) {
                        lastDetectedUrl = url
                        onOAuthUrl(url)
                    }
                    val code = deviceCodeRegex?.find(line)?.groupValues?.getOrNull(1)
                    if (code != null) {
                        _pendingDeviceCode.value = PendingDeviceCode(code, lastDetectedUrl)
                    }
                    if (PROMPT_REGEX.containsMatchIn(line)) {
                        _pendingPrompt.value = PendingStdinPrompt(line)
                    }
                }
            }.apply { start() }

            while (proc.isAlive) {
                if (System.currentTimeMillis() - lastOutputAt > IDLE_PROMPT_MS && _pendingPrompt.value == null) {
                    _pendingPrompt.value = PendingStdinPrompt("Process waiting for input")
                }
                proc.waitFor(250, TimeUnit.MILLISECONDS)
            }
            readerThread.join(1000)
            _pendingPrompt.value = null
            activeWriter = null
            val exitCode = proc.exitValue()
            if (exitCode == 0) Result.success(0) else Result.failure(IllegalStateException("Command exited $exitCode"))
        } catch (t: Throwable) {
            _pendingPrompt.value = null
            activeWriter = null
            Result.failure(t)
        }
    }

    fun submitStdin(input: String) {
        runCatching {
            activeWriter?.apply {
                write(input)
                newLine()
                flush()
            }
        }
        _pendingPrompt.value = null
    }

    fun handleOAuthCallback(payload: String) {
        logStore.append("cli", "Received OAuth callback payload")
        if (activeWriter != null && payload.isNotBlank()) {
            submitStdin(payload)
        }
    }

    fun dismissDeviceCode() {
        _pendingDeviceCode.value = null
    }

    companion object {
        private const val IDLE_PROMPT_MS = 5_000L
        private val ANSI_REGEX = Regex("\\u001B\\[[;?0-9]*[A-Za-z]")
        private val PROMPT_REGEX = Regex("(?i)(\\[y/n]|\\(y/n\\)|enter code|password:|passphrase:|press enter)")
        private val DEFAULT_OAUTH_REGEX = Regex("https://[^\\s\"']+oauth[^\\s\"']+")
        private val DEFAULT_DEVICE_CODE_REGEX = Regex("(?:code|Code):\\s*([A-Z0-9-]{4,12})")

        internal fun stripAnsi(input: String): String = ANSI_REGEX.replace(input, "")
    }
}
