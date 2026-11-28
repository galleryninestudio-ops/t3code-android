package com.t3code.diagnostics

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bounded persistent ring-buffered log store under `files/logs/` across named streams:
 * `bootstrap`, `apt`, `server`, `cli`, `webview`.
 */
class LogStore(private val context: Context) {

    val logsDir: File = File(context.filesDir, "logs").apply { mkdirs() }
    private val lock = Any()
    private val buffers = mutableMapOf<String, ArrayDeque<String>>()
    private val _streams = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val streams: StateFlow<Map<String, List<String>>> = _streams.asStateFlow()

    fun append(stream: String, line: String, traceId: String? = null) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val formatted = if (traceId != null) "[$ts][$traceId] $line" else "[$ts] $line"
        synchronized(lock) {
            val dq = buffers.getOrPut(stream) { ArrayDeque() }
            dq.addLast(formatted)
            while (dq.size > MAX_LINES_PER_STREAM) {
                dq.removeFirst()
            }
            val file = logFileFor(stream)
            if (file.exists() && file.length() > MAX_BYTES_PER_FILE) {
                val backup = File(logsDir, "${file.name}.1")
                backup.delete()
                file.renameTo(backup)
            }
            file.appendText(formatted + "\n")
            _streams.value = buffers.mapValues { it.value.toList() }
        }
    }

    fun readStream(stream: String): List<String> = synchronized(lock) {
        val mem = buffers[stream]
        if (mem != null && mem.isNotEmpty()) return mem.toList()
        val f = logFileFor(stream)
        if (!f.exists()) return emptyList()
        f.readLines().takeLast(MAX_LINES_PER_STREAM)
    }

    fun allStreamFiles(): List<File> =
        logsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".log") } ?: emptyList()

    private fun logFileFor(stream: String): File = when (stream) {
        "apt" -> File(logsDir, "apt_hooks.log")
        else -> File(logsDir, "${stream.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.log")
    }

    companion object {
        const val MAX_LINES_PER_STREAM = 5_000
        const val MAX_BYTES_PER_FILE = 2L * 1024 * 1024
    }
}
