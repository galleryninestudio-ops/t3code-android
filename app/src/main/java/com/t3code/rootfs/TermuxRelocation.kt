package com.t3code.rootfs

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Byte-for-byte path and ELF string relocator for Termux environments.
 * Rewrites `com.termux` (10 bytes) to a matching 10-byte `applicationId` (`com.t3code` / `dev.t3code`)
 * without shifting ELF offsets or breaking binary layouts.
 */
object TermuxRelocation {

    private const val TAG = "TermuxRelocation"
    const val TERMUX_PACKAGE = "com.termux"
    private const val ANTIGEM_PACKAGE = "ai.antigem"

    val SKIPPED_EXTENSIONS: Set<String> = setOf(
        "apk", "jar", "zip", "aar", "whl", "dex", "jmod", "png", "jpg", "webp", "wasm"
    )

    val KEPT_SUFFIXES: List<ByteArray> = listOf(".termuxam").map { it.toByteArray(Charsets.US_ASCII) }
    private val LOOKAHEAD = KEPT_SUFFIXES.maxOfOrNull { it.size } ?: 0
    private const val CHUNK = 256 * 1024
    private const val SLASH = '/'.code.toByte()

    data class Stats(var files: Int = 0, var patchedFiles: Int = 0, var links: Int = 0)

    /** Returns this app's package name if it is valid for 10-byte relocation; null otherwise. */
    fun targetPackage(context: Context): String? =
        context.packageName.takeIf { it != TERMUX_PACKAGE && it.length == TERMUX_PACKAGE.length }

    fun relocateIfNeeded(context: Context, root: File, onProgress: ((Int) -> Unit)? = null): Stats? {
        val pkg = targetPackage(context) ?: return null
        return relocateTree(root, pkg, onProgress)
    }

    /**
     * Rewrites files and symlink targets under [root].
     * When [pathsOnly] is true (e.g., `home/`), only `/com.termux` (and `/ai.antigem` if [releasePaths])
     * immediately following `/` are rewritten so user code identifiers are left intact.
     */
    fun relocateTree(
        root: File,
        newPackage: String,
        onProgress: ((Int) -> Unit)? = null,
        pathsOnly: Boolean = false,
        releasePaths: Boolean = false,
    ): Stats {
        val old = TERMUX_PACKAGE.toByteArray(Charsets.US_ASCII)
        val new = newPackage.toByteArray(Charsets.US_ASCII)
        require(old.size == new.size) { "$newPackage must have length ${old.size}" }
        val antigem = if (releasePaths && newPackage != ANTIGEM_PACKAGE) {
            ANTIGEM_PACKAGE.toByteArray(Charsets.US_ASCII)
        } else {
            null
        }
        val stats = Stats()
        if (!root.exists()) return stats

        val dirs = ArrayDeque<File>().apply { add(root) }
        while (dirs.isNotEmpty()) {
            val dir = dirs.removeLast()
            val children = if (dir.name == ".git") {
                arrayOf(File(dir, "config"))
            } else {
                dir.listFiles() ?: continue
            }
            for (f in children) {
                val isSym = isSymlinkCompat(f)
                when {
                    isSym -> {
                        if (relink(f, newPackage, pathsOnly, antigem != null)) stats.links++
                    }
                    f.isDirectory -> dirs.add(f)
                    f.isFile -> {
                        stats.files++
                        if (patchFile(f, old, new, pathsOnly, antigem)) stats.patchedFiles++
                        if (stats.files % 500 == 0) onProgress?.invoke(stats.files)
                    }
                }
            }
        }
        return stats
    }

    internal fun rewriteBytes(
        bytes: ByteArray,
        newPackage: String,
        pathsOnly: Boolean = false,
        releasePaths: Boolean = false,
    ): ByteArray {
        val out = bytes.copyOf()
        val old = TERMUX_PACKAGE.toByteArray(Charsets.US_ASCII)
        val new = newPackage.toByteArray(Charsets.US_ASCII)
        val antigem = if (releasePaths && newPackage != ANTIGEM_PACKAGE) {
            ANTIGEM_PACKAGE.toByteArray(Charsets.US_ASCII)
        } else {
            null
        }
        rewriteSpan(out, out.size, out.size - old.size, old, new, pathsOnly, antigem, prevTail = 0)
        return out
    }

    private fun isSymlinkCompat(file: File): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || isJvmTest()) {
            runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
        } else {
            runCatching {
                val mode = Os.lstat(file.absolutePath).st_mode
                (mode and 0xF000) == 0xA000
            }.getOrDefault(false)
        }

    private fun isJvmTest(): Boolean =
        runCatching { System.getProperty("java.vm.name")?.contains("Dalvik", ignoreCase = true) != true }
            .getOrDefault(false)

    private fun readSymlinkCompat(link: File): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || isJvmTest()) {
            runCatching { Files.readSymbolicLink(link.toPath()).toString() }.getOrNull()
        } else {
            runCatching { Os.readlink(link.absolutePath) }.getOrNull()
        }

    private fun createSymlinkCompat(target: String, link: File): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || isJvmTest()) {
            runCatching {
                Files.createSymbolicLink(link.toPath(), Paths.get(target))
                true
            }.getOrDefault(false)
        } else {
            runCatching {
                Os.symlink(target, link.absolutePath)
                true
            }.getOrDefault(false)
        }

    private fun relink(link: File, newPackage: String, pathsOnly: Boolean, releasePaths: Boolean): Boolean {
        val target = readSymlinkCompat(link) ?: return false
        if (!target.contains(TERMUX_PACKAGE) && !(releasePaths && target.contains(ANTIGEM_PACKAGE))) {
            return false
        }
        val rewritten = String(
            rewriteBytes(target.toByteArray(Charsets.UTF_8), newPackage, pathsOnly, releasePaths),
            Charsets.UTF_8
        )
        if (rewritten == target) return false
        link.delete()
        return createSymlinkCompat(rewritten, link)
    }

    private fun patchFile(
        file: File,
        old: ByteArray,
        new: ByteArray,
        pathsOnly: Boolean,
        antigem: ByteArray?,
    ): Boolean {
        val ext = file.extension.lowercase()
        if (ext in SKIPPED_EXTENSIONS || !file.canRead()) return false
        val len = file.length()
        if (len < old.size) return false

        val wasReadOnly = !file.canWrite()
        if (wasReadOnly && !file.setWritable(true, true)) {
            return false
        }

        var changed = false
        try {
            RandomAccessFile(file, "rw").use { raf ->
                val look = old.size - 1 + LOOKAHEAD
                val buf = ByteArray(CHUNK + look)
                var pos = 0L
                var filled = 0
                var prevTail: Byte = 0
                while (true) {
                    if (filled < buf.size && pos + filled < len) {
                        raf.seek(pos + filled)
                    }
                    while (filled < buf.size && pos + filled < len) {
                        val toRead = minOf(buf.size - filled, (len - (pos + filled)).toInt())
                        val read = raf.read(buf, filled, toRead)
                        if (read <= 0) break
                        filled += read
                    }
                    if (filled < old.size) break
                    val eof = (pos + filled) >= len
                    val limit = if (eof) filled - old.size else filled - old.size - LOOKAHEAD
                    if (limit >= 0) {
                        val (done, modified) = rewriteSpan(
                            buf, filled, limit, old, new, pathsOnly, antigem, prevTail
                        )
                        if (modified) {
                            changed = true
                            raf.seek(pos)
                            raf.write(buf, 0, done)
                        }
                        if (done > 0) {
                            prevTail = buf[done - 1]
                            System.arraycopy(buf, done, buf, 0, filled - done)
                            pos += done
                            filled -= done
                        } else {
                            break
                        }
                    } else {
                        break
                    }
                    if (eof && filled < old.size) break
                }
            }
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Patching ${file.absolutePath} failed: ${e.message}") }
        } finally {
            if (wasReadOnly) {
                file.setWritable(false, true)
            }
        }
        return changed
    }

    private fun rewriteSpan(
        buf: ByteArray,
        n: Int,
        limit: Int,
        old: ByteArray,
        new: ByteArray,
        pathsOnly: Boolean,
        antigem: ByteArray?,
        prevTail: Byte,
    ): Pair<Int, Boolean> {
        var changed = false
        var i = 0
        while (i <= limit) {
            val matchOld = matchesAt(buf, n, i, old)
            val matchAntigem = !matchOld && antigem != null && matchesAt(buf, n, i, antigem)
            if (!matchOld && !matchAntigem) {
                i++
                continue
            }
            val tokenLen = old.size
            val precededBySlash = if (i > 0) buf[i - 1] == SLASH else prevTail == SLASH
            if (pathsOnly && !precededBySlash) {
                i += tokenLen
                continue
            }
            if (matchOld && isKeptSuffix(buf, n, i + tokenLen)) {
                i += tokenLen
                continue
            }
            System.arraycopy(new, 0, buf, i, tokenLen)
            changed = true
            i += tokenLen
        }
        val done = minOf(n, maxOf(0, maxOf(limit + 1, i)))
        return done to changed
    }

    private fun matchesAt(buf: ByteArray, n: Int, offset: Int, needle: ByteArray): Boolean {
        if (offset + needle.size > n) return false
        for (k in needle.indices) {
            if (buf[offset + k] != needle[k]) return false
        }
        return true
    }

    private fun isKeptSuffix(buf: ByteArray, n: Int, afterOffset: Int): Boolean {
        for (suffix in KEPT_SUFFIXES) {
            if (matchesAt(buf, n, afterOffset, suffix)) return true
        }
        return false
    }

    /**
     * Links `$PREFIX/libexec/t3code/relocate-debs -> $nativeLibDir/librelocate_debs.so`
     * and configures `apt`/`dpkg` hooks to rewrite `.deb` packages before unpacking.
     */
    fun ensurePackageHooks(
        prefixDir: File,
        nativeLibDir: String,
        packageName: String,
        logsDir: File,
    ) {
        val libexecDir = File(prefixDir, "libexec/t3code").apply { mkdirs() }
        val relocatorLink = File(libexecDir, "relocate-debs")
        val targetBin = File(nativeLibDir, "librelocate_debs.so")
        if (targetBin.exists()) {
            relocatorLink.delete()
            try {
                Os.symlink(targetBin.absolutePath, relocatorLink.absolutePath)
            } catch (e: Exception) {
                Log.w(TAG, "Failed linking relocate-debs: ${e.message}")
            }
        }

        val prefix = prefixDir.absolutePath
        val relocatorCmd = relocatorLink.absolutePath
        val logFile = File(logsDir, "apt_hooks.log").absolutePath
        val hookScript = File(libexecDir, "apt-relocate-hook.sh")
        writeIfChanged(
            hookScript,
            """
            |#!$prefix/bin/sh
            |set -e
            |exec "$relocatorCmd" --apt --to "$packageName" --keep ".termuxam" >>"$logFile" 2>&1
            |""".trimMargin(),
            executable = true,
        )

        val aptConf = File(prefixDir, "etc/apt/apt.conf.d/99t3code-relocate")
        writeIfChanged(
            aptConf,
            """
            |DPkg::Pre-Install-Pkgs { "${hookScript.absolutePath}"; };
            |""".trimMargin(),
            executable = false,
        )

        val realDpkg = File(prefixDir, "bin/dpkg")
        val backupDpkg = File(prefixDir, "bin/dpkg.real")
        if (realDpkg.exists() && !backupDpkg.exists() && !isScript(realDpkg)) {
            realDpkg.renameTo(backupDpkg)
        }
        if (backupDpkg.exists()) {
            writeIfChanged(
                realDpkg,
                """
                |#!$prefix/bin/sh
                |if [ -z "${'$'}{DPKG_FRONTEND_LOCKED:-}" ]; then
                |  for arg in "${'$'}@"; do
                |    case "${'$'}arg" in
                |      *.deb)
                |        [ -f "${'$'}arg" ] && printf '%s\n' "${'$'}arg" | "$relocatorCmd" --to "$packageName" --keep ".termuxam" >>"$logFile" 2>&1 || true
                |        ;;
                |    esac
                |  done
                |fi
                |exec "${backupDpkg.absolutePath}" "${'$'}@"
                |""".trimMargin(),
                executable = true,
            )
        }
    }

    private fun isScript(file: File): Boolean = try {
        file.inputStream().use {
            val b = ByteArray(2)
            it.read(b) == 2 && b[0] == '#'.code.toByte() && b[1] == '!'.code.toByte()
        }
    } catch (_: Exception) {
        false
    }

    internal fun writeIfChanged(file: File, content: String, executable: Boolean) {
        if (file.isFile && runCatching { file.readText() == content }.getOrDefault(false)) return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(content)
        try {
            Os.chmod(tmp.absolutePath, if (executable) 0x1ED else 0x1A4)
        } catch (_: Exception) {
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
