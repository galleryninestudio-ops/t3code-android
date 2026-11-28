package com.t3code.supervisor

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.system.Os
import com.t3code.BuildConfig
import com.t3code.diagnostics.LogStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream

/**
 * Handles asset extraction (`assets/app_server/` -> `files/app_server/`),
 * pre-upgrade state snapshots, setsid/PGID cleanup, and `.git` lock detection.
 */
class ProcessGuardian(
    private val context: Context,
    private val logStore: LogStore,
) {
    private val filesDir: File get() = context.filesDir
    private val runDir: File get() = File(filesDir, "run").apply { mkdirs() }
    val appServerDir: File get() = File(filesDir, "app_server")
    val stateDir: File get() = File(filesDir, "home/state")
    val workspacesDir: File get() = File(filesDir, "home/workspaces")
    val pgidFile: File get() = File(runDir, "t3code.pgid")
    val pidFile: File get() = File(runDir, "t3code.pid")

    fun ensureAppServerExtracted() {
        val marker = File(appServerDir, ".version_code")
        val current = BuildConfig.VERSION_CODE.toString()
        if (marker.isFile && marker.readText().trim() == current && File(appServerDir, "dist/bin.mjs").exists()) {
            return
        }
        snapshotStateBeforeUpgrade()
        val staging = File(filesDir, ".staging_app_server_${System.currentTimeMillis()}").apply { mkdirs() }
        val backup = File(filesDir, "app_server.bak")
        try {
            copyAssetDir("app_server", staging)
            File(staging, ".version_code").writeText(current)
            if (backup.exists()) backup.deleteRecursively()
            if (appServerDir.exists()) appServerDir.renameTo(backup)
            if (!staging.renameTo(appServerDir)) {
                if (backup.exists()) backup.renameTo(appServerDir)
                throw IllegalStateException("Atomic app_server swap failed")
            }
            if (backup.exists()) backup.deleteRecursively()
            logStore.append("server", "Extracted bundled app_server for versionCode=$current")
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun copyAssetDir(assetPath: String, destDir: File) {
        val children = context.assets.list(assetPath) ?: return
        if (children.isEmpty()) {
            destDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { inp ->
                FileOutputStream(destDir).use { out -> inp.copyTo(out) }
            }
            return
        }
        destDir.mkdirs()
        for (child in children) {
            copyAssetDir("$assetPath/$child", File(destDir, child))
        }
    }

    private fun snapshotStateBeforeUpgrade() {
        if (!stateDir.exists()) return
        val backupsDir = File(filesDir, "home/state_backups").apply { mkdirs() }
        val snap = File(backupsDir, "pre_${BuildConfig.VERSION_CODE}_${System.currentTimeMillis()}")
        runCatching {
            stateDir.copyRecursively(snap, overwrite = true)
            logStore.append("server", "Snapshotted t3code state to ${snap.name}")
        }.onFailure {
            logStore.append("server", "State snapshot failed: ${it.message}")
        }
    }

    /**
     * Kills any leftover `t3code` process group after validating `/proc/<pgid>/cmdline`
     * so recycled PIDs belonging to unrelated apps are never signaled.
     */
    fun cleanupOrphanedProcessGroup() {
        if (!pgidFile.isFile) return
        val pgid = pgidFile.readText().trim().toIntOrNull()
        if (pgid != null && pgid > 1 && isT3CodeProcess(pgid)) {
            logStore.append("server", "Cleaning orphaned process group pgid=$pgid")
            sendSignal(-pgid, SIGTERM)
            Thread.sleep(1500)
            if (isT3CodeProcess(pgid)) {
                sendSignal(-pgid, SIGKILL)
            }
        }
        pgidFile.delete()
        pidFile.delete()
    }

    fun writeBootstrapTokenFile(
        oneTimeToken: String,
        port: Int,
        t3Home: String,
        host: String = "127.0.0.1",
    ): File {
        val tokenFile = File(runDir, "bootstrap_${System.currentTimeMillis()}.json")
        val payload = Json.encodeToString(
            buildJsonObject {
                put("mode", "desktop")
                put("noBrowser", true)
                put("port", port)
                put("t3Home", t3Home)
                put("host", host)
                put("desktopBootstrapToken", oneTimeToken)
                put("tailscaleServeEnabled", false)
                put("tailscaleServePort", 443)
            }
        )
        tokenFile.writeText("$payload\n")
        runCatching { Os.chmod(tokenFile.absolutePath, 0x180) } // 0600
        return tokenFile
    }

    fun buildLaunchCommand(nodePath: String, serverEntryPath: String, args: List<String>, tokenFile: File): List<String> {
        val shPath = File(filesDir, "usr/bin/sh").absolutePath
        val escapedArgs = args.joinToString(" ") { shellQuote(it) }
        val wrapper = """
            exec 3< ${shellQuote(tokenFile.absolutePath)}
            rm -f ${shellQuote(tokenFile.absolutePath)}
            echo ${'$'}${'$'} > ${shellQuote(pidFile.absolutePath)}
            echo ${'$'}${'$'} > ${shellQuote(pgidFile.absolutePath)}
            exec ${shellQuote(nodePath)} ${shellQuote(serverEntryPath)} $escapedArgs --bootstrap-fd 3
        """.trimIndent()
        val setsid = File(filesDir, "usr/bin/setsid")
        return if (setsid.exists()) {
            listOf(setsid.absolutePath, shPath, "-c", wrapper)
        } else {
            listOf(shPath, "-c", wrapper)
        }
    }

    fun scanStaleGitLocks(): List<File> {
        if (!workspacesDir.exists()) return emptyList()
        val locks = mutableListOf<File>()
        workspacesDir.listFiles()?.forEach { repo ->
            val gitDir = File(repo, ".git")
            if (!gitDir.isDirectory) return@forEach
            gitDir.walkTopDown().forEach { f ->
                if (f.isFile && f.name.endsWith(".lock")) locks += f
            }
        }
        return locks
    }

    fun checkLastProcessExitReason(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val reasons = am.getHistoricalProcessExitReasons(context.packageName, 0, 3)
        val latest = reasons.firstOrNull() ?: return null
        return "reason=${latest.reason} status=${latest.status} desc=${latest.description}"
    }

    internal fun isT3CodeProcess(pid: Int): Boolean {
        val cmdlineFile = File("/proc/$pid/cmdline")
        if (!cmdlineFile.isFile) return false
        val cmd = runCatching { cmdlineFile.readText().replace('\u0000', ' ') }.getOrDefault("")
        return cmd.contains("app_server") || cmd.contains("bin.mjs") || cmd.contains("t3code")
    }

    private fun sendSignal(target: Int, sig: Int) {
        runCatching { Os.kill(target, sig) }
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

    companion object {
        private const val SIGTERM = 15
        private const val SIGKILL = 9
    }
}
