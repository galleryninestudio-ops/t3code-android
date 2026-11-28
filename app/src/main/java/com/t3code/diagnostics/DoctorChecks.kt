package com.t3code.diagnostics

import android.content.Context
import android.os.Build
import com.t3code.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class CheckItem(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class DoctorResult(
    val checks: List<CheckItem>,
) {
    val allPassed: Boolean get() = checks.all { it.passed }
}

/**
 * Separates [verifyCoreRuntime] (binaries, glibc loader, TLS CA bundles — run during rootfs swap)
 * from [verifyServerHealth] (`127.0.0.1` HTTP 200 check — run after `DaemonSupervisor` boots `t3code`).
 */
class DoctorChecks(
    private val context: Context,
    private val logStore: LogStore,
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    fun verifyCoreRuntime(): DoctorResult {
        val prefix = File(context.filesDir, "usr")
        val checks = mutableListOf<CheckItem>()

        checks += probeBinary(prefix, "node", listOf("--version"))
        checks += probeBinary(prefix, "git", listOf("--version"))
        checks += probeBinary(prefix, "rg", listOf("--version"))

        val glibcLoader = File(prefix, "glibc/lib/ld-linux-aarch64.so.1")
        checks += CheckItem(
            name = "glibc_loader",
            passed = glibcLoader.exists(),
            detail = if (glibcLoader.exists()) glibcLoader.absolutePath else "Missing ld-linux-aarch64.so.1",
        )

        val bionicCa = File(prefix, "etc/tls/cert.pem")
        val glibcCa = File(prefix, "glibc/etc/ssl/certs/ca-certificates.crt")
        val caPassed = bionicCa.exists() || glibcCa.exists()
        checks += CheckItem(
            name = "tls_ca_bundle",
            passed = caPassed,
            detail = when {
                bionicCa.exists() -> bionicCa.absolutePath
                glibcCa.exists() -> glibcCa.absolutePath
                else -> "Missing TLS CA bundle in $prefix/etc/tls/cert.pem"
            },
        )
        return DoctorResult(checks)
    }

    fun verifyServerHealth(port: Int): CheckItem {
        return try {
            val req = Request.Builder().url("http://127.0.0.1:$port/").get().build()
            httpClient.newCall(req).execute().use { resp ->
                CheckItem(
                    name = "server_loopback_http",
                    passed = resp.code in 200..399,
                    detail = "HTTP ${resp.code} on 127.0.0.1:$port",
                )
            }
        } catch (t: Throwable) {
            CheckItem("server_loopback_http", false, t.message ?: "Loopback check failed")
        }
    }

    fun exportDiagnosticZip(
        exactSecrets: Collection<String>,
        serverPort: Int? = null,
    ): File {
        val exportsDir = File(logStore.logsDir, "exports").apply { mkdirs() }
        val outFile = File(exportsDir, "t3code_diag_${System.currentTimeMillis()}.zip")
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            val metadata = buildString {
                appendLine("model=${Build.MODEL}")
                appendLine("sdk=${Build.VERSION.SDK_INT}")
                appendLine("abi=${Build.SUPPORTED_ABIS.joinToString()}")
                appendLine("package=${context.packageName}")
                appendLine("versionCode=${BuildConfig.VERSION_CODE}")
                appendLine("versionName=${BuildConfig.VERSION_NAME}")
                appendLine("t3codeCommit=${BuildConfig.T3CODE_COMMIT}")
                val core = verifyCoreRuntime()
                core.checks.forEach { appendLine("core.${it.name}=${it.passed}:${it.detail}") }
                if (serverPort != null) {
                    val srv = verifyServerHealth(serverPort)
                    appendLine("server.${srv.name}=${srv.passed}:${srv.detail}")
                }
            }
            zos.putNextEntry(ZipEntry("doctor_summary.txt"))
            zos.write(LogRedactor.redact(metadata, exactSecrets).toByteArray(Charsets.UTF_8))
            zos.closeArchiveEntry()

            val rootfsManifest = File(context.filesDir, "usr/etc/rootfs_manifest.json")
            if (rootfsManifest.isFile) {
                zos.putNextEntry(ZipEntry("rootfs_manifest.json"))
                zos.write(rootfsManifest.readBytes())
                zos.closeArchiveEntry()
            }

            val toolchainManifest = File(context.filesDir, "home/toolchains/toolchain_manifest.json")
            if (toolchainManifest.isFile) {
                zos.putNextEntry(ZipEntry("toolchain_manifest.json"))
                zos.write(toolchainManifest.readBytes())
                zos.closeArchiveEntry()
            }

            for (logFile in logStore.allStreamFiles()) {
                zos.putNextEntry(ZipEntry("logs/${logFile.name}"))
                val scrubbed = LogRedactor.redact(logFile.readText(), exactSecrets)
                zos.write(scrubbed.toByteArray(Charsets.UTF_8))
                zos.closeArchiveEntry()
            }
        }
        return outFile
    }

    private fun probeBinary(prefix: File, binName: String, args: List<String>): CheckItem {
        val bin = File(prefix, "bin/$binName")
        if (!bin.exists()) {
            return CheckItem(binName, false, "Missing ${bin.absolutePath}")
        }
        return try {
            val pb = ProcessBuilder(listOf(bin.absolutePath) + args).redirectErrorStream(true)
            pb.environment().apply {
                put("PREFIX", prefix.absolutePath)
                put("LD_LIBRARY_PATH", File(prefix, "lib").absolutePath)
            }
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            val exited = proc.waitFor(5, TimeUnit.SECONDS)
            if (!exited) proc.destroyForcibly()
            val ok = exited && proc.exitValue() == 0
            CheckItem(binName, ok, if (ok) out.lines().firstOrNull().orEmpty() else "exit=${proc.exitValue()} $out")
        } catch (t: Throwable) {
            CheckItem(binName, false, t.message ?: "exec failed")
        }
    }
}
