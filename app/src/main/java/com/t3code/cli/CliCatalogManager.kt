package com.t3code.cli

import android.content.Context
import android.system.Os
import com.t3code.diagnostics.LogStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CliCatalogEntry(
    val id: String,
    val displayName: String,
    val pinnedVersion: String,
    val installMethod: String,
    val sourceUrlOrPkg: String,
    val sha256OrIntegrity: String,
    val binaryName: String,
    val requiresGlibc: Boolean,
    val nonInteractiveFlags: List<String>,
    val oauthUrlRegex: String,
    val deviceCodeRegex: String,
    val configAdapterType: String,
)

@Serializable
data class InstalledToolchainRecord(
    val id: String,
    val version: String,
    val installPath: String,
    val installedAtEpochMs: Long,
)

/**
 * Installs, updates, and rolls back CLI coding agents in `files/home/toolchains/`
 * outside `$PREFIX`, keeping atomic `.prev` slots and `glibc`/Bionic wrapper isolation.
 */
class CliCatalogManager(
    private val context: Context,
    private val logStore: LogStore,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    val prefixDir: File get() = File(context.filesDir, "usr")
    val homeDir: File get() = File(context.filesDir, "home")
    val toolchainsRoot: File get() = File(homeDir, "toolchains")
    val binDir: File get() = File(toolchainsRoot, "bin").apply { mkdirs() }
    val prevDir: File get() = File(toolchainsRoot, ".prev").apply { mkdirs() }
    val bionicShimsDir: File get() = File(toolchainsRoot, "bionic-shims").apply { mkdirs() }
    val manifestFile: File get() = File(toolchainsRoot, "toolchain_manifest.json")

    fun loadCatalog(): List<CliCatalogEntry> {
        val text = context.assets.open("cli_catalog.json").bufferedReader().readText()
        return json.decodeFromString(text)
    }

    fun loadToolchainManifest(): Map<String, InstalledToolchainRecord> {
        if (!manifestFile.isFile) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, InstalledToolchainRecord>>(manifestFile.readText())
        }.getOrDefault(emptyMap())
    }

    suspend fun installOrUpdate(entry: CliCatalogEntry, mediator: HeadlessPtyMediator): Result<InstalledToolchainRecord> {
        ensureBionicShims()
        val agentRoot = File(toolchainsRoot, entry.id)
        val versionDir = File(agentRoot, entry.pinnedVersion).apply { mkdirs() }
        val prevBackup = File(prevDir, entry.id)

        if (agentRoot.exists()) {
            prevBackup.deleteRecursively()
            agentRoot.copyRecursively(prevBackup, overwrite = true)
        }

        val prefix = prefixDir.absolutePath
        val cmd = when (entry.installMethod) {
            "npm" -> "NPM_CONFIG_PREFIX=${shellQuote(versionDir.absolutePath)} $prefix/bin/npm install -g ${entry.sourceUrlOrPkg}"
            "curl-binary" -> "HOME=${shellQuote(versionDir.absolutePath)} $prefix/bin/curl -fsSL ${entry.sourceUrlOrPkg} | $prefix/bin/bash"
            else -> return Result.failure(IllegalArgumentException("Unsupported installMethod ${entry.installMethod}"))
        }

        val res = mediator.runCommand(cmd)
        if (res.isFailure) {
            return Result.failure(res.exceptionOrNull() ?: IllegalStateException("Install failed"))
        }

        if (entry.requiresGlibc) {
            ensureClaudeWrapper(versionDir)
        } else {
            val installedBin = File(versionDir, "bin/${entry.binaryName}")
            val link = File(binDir, entry.binaryName)
            if (installedBin.exists()) {
                link.delete()
                runCatching { Os.symlink(installedBin.absolutePath, link.absolutePath) }
            }
        }

        val record = InstalledToolchainRecord(
            id = entry.id,
            version = entry.pinnedVersion,
            installPath = versionDir.absolutePath,
            installedAtEpochMs = System.currentTimeMillis(),
        )
        val updated = loadToolchainManifest().toMutableMap().apply { put(entry.id, record) }
        manifestFile.parentFile?.mkdirs()
        manifestFile.writeText(json.encodeToString(updated))
        logStore.append("cli", "Installed ${entry.id} (${entry.pinnedVersion}) into ${versionDir.absolutePath}")
        return Result.success(record)
    }

    fun rollback(agentId: String): Boolean {
        val prevBackup = File(prevDir, agentId)
        if (!prevBackup.exists()) return false
        val agentRoot = File(toolchainsRoot, agentId)
        agentRoot.deleteRecursively()
        return prevBackup.copyRecursively(agentRoot, overwrite = true)
    }

    fun ensureClaudeWrapper(installBase: File) {
        val prefix = prefixDir.absolutePath
        val glibcLib = File(prefixDir, "glibc/lib").absolutePath
        val loader = "$glibcLib/ld-linux-aarch64.so.1"
        val wrapper = File(binDir, "claude")
        val script = """
            |#!$prefix/bin/bash
            |set -e
            |TARGET=""
            |for candidate in "${installBase.absolutePath}/.local/bin/claude" "${installBase.absolutePath}/bin/claude"; do
            |  if [ -e "${'$'}candidate" ]; then TARGET="${'$'}candidate"; break; fi
            |done
            |if [ -z "${'$'}TARGET" ]; then
            |  echo "Claude binary missing in ${installBase.absolutePath}" >&2
            |  exit 127
            |fi
            |export SHELL="$prefix/bin/bash"
            |export SSL_CERT_FILE="$prefix/etc/tls/cert.pem"
            |export PATH="${bionicShimsDir.absolutePath}:$prefix/bin:${'$'}PATH"
            |unset LD_PRELOAD
            |exec "$loader" --library-path "$glibcLib" "${'$'}TARGET" "${'$'}@"
            |""".trimMargin()
        wrapper.writeText(script)
        wrapper.setExecutable(true, false)
    }

    fun ensureBionicShims() {
        val prefix = prefixDir.absolutePath
        val preload = "$prefix/lib/libtermux-exec.so"
        for (tool in listOf("git", "bash", "sh", "node", "rg")) {
            val real = "$prefix/bin/$tool"
            val shim = File(bionicShimsDir, tool)
            shim.writeText(
                """
                |#!$prefix/bin/sh
                |export LD_PRELOAD="$preload"
                |export LD_LIBRARY_PATH="$prefix/lib"
                |exec "$real" "${'$'}@"
                |""".trimMargin()
            )
            shim.setExecutable(true, false)
        }
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"
}
