package com.t3code.rootfs

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import com.t3code.BuildConfig
import com.t3code.diagnostics.DoctorChecks
import com.t3code.diagnostics.LogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class BootstrapSource {
    data class DefaultCoreRootfs(
        val url: String = DEFAULT_ROOTFS_URL,
        val expectedSha256: String = DEFAULT_ROOTFS_SHA256,
    ) : BootstrapSource()

    data class MinimalTermuxBootstrap(
        val bootstrapUrl: String = DEFAULT_MINIMAL_BOOTSTRAP_URL,
    ) : BootstrapSource()

    data class LocalZipUri(val uri: Uri) : BootstrapSource()

    companion object {
        const val DEFAULT_ROOTFS_URL =
            "https://github.com/galleryninestudio-ops/t3code-android/releases/download/rootfs-v1/t3code-rootfs-arm64.zip"
        // Placeholder until first CI rootfs-v1 artifact build computes digest; non-empty hex enables strict verification.
        const val DEFAULT_ROOTFS_SHA256 = ""
        const val DEFAULT_MINIMAL_BOOTSTRAP_URL =
            "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip"
    }
}

sealed class InstallerState {
    data object Idle : InstallerState()
    data class Running(val step: String, val progress: Float) : InstallerState()
    data class Ready(val manifest: RootfsManifest) : InstallerState()
    data class Error(val message: String) : InstallerState()
}

/**
 * Staged atomic installer, ELF 16 KB validator, backup packager, and primary-user guard.
 */
class RootfsProvisioner(
    private val context: Context,
    private val logStore: LogStore,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<InstallerState>(InstallerState.Idle)
    val state: StateFlow<InstallerState> = _state.asStateFlow()

    val filesDir: File get() = context.filesDir
    val prefixDir: File get() = File(filesDir, "usr")
    val homeDir: File get() = File(filesDir, "home")
    val workspacesDir: File get() = File(homeDir, "workspaces")
    val toolchainsDir: File get() = File(homeDir, "toolchains")
    val stateDir: File get() = File(homeDir, "state")

    fun ensurePrimaryUserPath(): Result<Unit> {
        val path = filesDir.absolutePath
        return if (path.startsWith("/data/user/0/") || path.startsWith("/data/data/")) {
            Result.success(Unit)
        } else {
            Result.failure(
                IllegalStateException(
                    "Unsupported Android profile ($path). t3code-android requires primary user 0 (/data/user/0/)."
                )
            )
        }
    }

    fun hasSufficientDiskSpace(requiredBytes: Long = MIN_FREE_DISK_BYTES): Boolean =
        filesDir.usableSpace >= requiredBytes

    fun isInstalled(): Boolean {
        val node = File(prefixDir, "bin/node")
        val manifest = File(prefixDir, RootfsManifest.RELATIVE_PATH)
        return node.exists() && manifest.exists()
    }

    suspend fun install(source: BootstrapSource): Result<RootfsManifest> = withContext(Dispatchers.IO) {
        ensurePrimaryUserPath().getOrElse {
            _state.value = InstallerState.Error(it.message ?: "Unsupported user profile")
            return@withContext Result.failure(it)
        }
        val pkg = TermuxRelocation.targetPackage(context)
            ?: return@withContext Result.failure(IllegalStateException("Package ID must be 10 bytes"))

        if (!hasSufficientDiskSpace(MIN_FREE_DISK_BYTES)) {
            val msg = "Insufficient free internal storage: at least 2.5 GB required."
            _state.value = InstallerState.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val stagingRoot = File(filesDir, ".staging/${UUID.randomUUID()}").apply { mkdirs() }
        val backupUsr = File(filesDir, "usr.bak")
        return@withContext try {
            _state.value = InstallerState.Running("Preparing archive", 0.1f)
            val archiveFile = File(stagingRoot, "rootfs.zip")
            when (source) {
                is BootstrapSource.DefaultCoreRootfs -> {
                    downloadWithResume(source.url, archiveFile) { frac ->
                        _state.value = InstallerState.Running("Downloading core rootfs", 0.1f + 0.35f * frac)
                    }
                    if (source.expectedSha256.isNotBlank()) {
                        verifySha256(archiveFile, source.expectedSha256)
                    }
                }
                is BootstrapSource.MinimalTermuxBootstrap -> {
                    downloadWithResume(source.bootstrapUrl, archiveFile) { frac ->
                        _state.value = InstallerState.Running("Downloading Termux bootstrap", 0.1f + 0.35f * frac)
                    }
                }
                is BootstrapSource.LocalZipUri -> {
                    val sizeBytes = queryUriSize(source.uri)
                    if (sizeBytes > 0 && !hasSufficientDiskSpace(sizeBytes * 2)) {
                        throw IllegalStateException("Insufficient disk space: 2x archive size required.")
                    }
                    context.contentResolver.openInputStream(source.uri)?.use { input ->
                        FileOutputStream(archiveFile).use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Could not open backup archive URI.")
                }
            }

            _state.value = InstallerState.Running("Extracting rootfs into staging", 0.5f)
            val stagedUsr = File(stagingRoot, "usr").apply { mkdirs() }
            val stagedHome = File(stagingRoot, "home")
            extractRootfsArchive(archiveFile, stagedUsr, stagedHome, source is BootstrapSource.MinimalTermuxBootstrap)

            _state.value = InstallerState.Running("Installing glibc runtime", 0.65f)
            unpackBundledGlibc(stagedUsr)

            _state.value = InstallerState.Running("Relocating Termux paths", 0.75f)
            TermuxRelocation.relocateTree(
                root = stagedUsr,
                newPackage = pkg,
                pathsOnly = false,
                releasePaths = source is BootstrapSource.LocalZipUri,
            )
            if (stagedHome.exists()) {
                TermuxRelocation.relocateTree(
                    root = stagedHome,
                    newPackage = pkg,
                    pathsOnly = true,
                    releasePaths = source is BootstrapSource.LocalZipUri,
                )
            }

            val hostPageSize = detectHostPageSize()
            if (hostPageSize >= 16384) {
                _state.value = InstallerState.Running("Checking 16 KB ELF alignment", 0.82f)
                verifyDirectoryElfAlignment(File(stagedUsr, "bin"), 16384)
                verifyDirectoryElfAlignment(File(stagedUsr, "lib"), 16384)
            }

            val manifest = RootfsManifest(
                abi = "arm64-v8a",
                applicationId = pkg,
                bootstrapSource = source::class.simpleName ?: "unknown",
                t3codeVersion = BuildConfig.T3CODE_COMMIT,
                elfPageSizeKb = (hostPageSize / 1024).toInt(),
                installedAtEpochMs = System.currentTimeMillis(),
            )
            File(stagedUsr, RootfsManifest.RELATIVE_PATH).apply {
                parentFile?.mkdirs()
                writeText(json.encodeToString(manifest))
            }

            _state.value = InstallerState.Running("Activating environment", 0.9f)
            workspacesDir.mkdirs()
            toolchainsDir.mkdirs()
            stateDir.mkdirs()
            if (backupUsr.exists()) backupUsr.deleteRecursively()
            if (prefixDir.exists() && !prefixDir.renameTo(backupUsr)) {
                throw IllegalStateException("Failed staging existing prefix to usr.bak")
            }
            if (!stagedUsr.renameTo(prefixDir)) {
                if (backupUsr.exists()) backupUsr.renameTo(prefixDir)
                throw IllegalStateException("Atomic prefix swap failed")
            }
            TermuxRelocation.ensurePackageHooks(
                prefixDir = prefixDir,
                nativeLibDir = context.applicationInfo.nativeLibraryDir,
                packageName = pkg,
                logsDir = logStore.logsDir,
            )
            if (stagedHome.exists()) {
                mergeHomeWithoutClobberingWorkspaces(stagedHome, homeDir)
            }

            if (source is BootstrapSource.MinimalTermuxBootstrap) {
                installMinimalBootstrapPackages(pkg)
            }

            val verify = DoctorChecks(context, logStore).verifyCoreRuntime()
            if (!verify.allPassed) {
                prefixDir.deleteRecursively()
                if (backupUsr.exists()) backupUsr.renameTo(prefixDir)
                val summary = verify.checks.filterNot { it.passed }.joinToString("; ") { "${it.name}: ${it.detail}" }
                throw IllegalStateException("Core runtime verification failed ($summary)")
            }
            if (backupUsr.exists()) backupUsr.deleteRecursively()
            logStore.append("bootstrap", "Rootfs installed successfully (${manifest.bootstrapSource})")
            _state.value = InstallerState.Ready(manifest)
            Result.success(manifest)
        } catch (t: Throwable) {
            logStore.append("bootstrap", "Install failed: ${t.message}")
            _state.value = InstallerState.Error(t.message ?: "Rootfs install failed")
            Result.failure(t)
        } finally {
            stagingRoot.deleteRecursively()
        }
    }

    fun createBackupZip(
        outputUri: Uri,
        includeSecrets: Boolean,
        includeWorkspaces: Boolean = false,
        exportedProvidersJson: String? = null,
    ): Result<File> {
        return try {
            val backupsDir = File(filesDir, "backups").apply { mkdirs() }
            val stagingZip = File(backupsDir, "t3code_backup_${System.currentTimeMillis()}.zip")
            ZipArchiveOutputStream(FileOutputStream(stagingZip)).use { zos ->
                appendDirectoryToZip(zos, prefixDir, "usr", includeSecrets, includeWorkspaces)
                appendDirectoryToZip(zos, homeDir, "home", includeSecrets, includeWorkspaces)
                if (includeSecrets && !exportedProvidersJson.isNullOrBlank()) {
                    val entry = ZipArchiveEntry("home/.config/t3code/providers_backup.json")
                    val bytes = exportedProvidersJson.toByteArray(Charsets.UTF_8)
                    entry.size = bytes.size.toLong()
                    zos.putArchiveEntry(entry)
                    zos.write(bytes)
                    zos.closeArchiveEntry()
                }
            }
            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                stagingZip.inputStream().use { it.copyTo(out) }
            }
            Result.success(stagingZip)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun appendDirectoryToZip(
        zos: ZipArchiveOutputStream,
        root: File,
        archivePrefix: String,
        includeSecrets: Boolean,
        includeWorkspaces: Boolean,
    ) {
        if (!root.exists()) return
        val stack = ArrayDeque<Pair<File, String>>().apply { add(root to archivePrefix) }
        while (stack.isNotEmpty()) {
            val (dir, relBase) = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (f in children) {
                val rel = "$relBase/${f.name}"
                if (shouldExcludeFromBackup(rel, includeSecrets, includeWorkspaces)) continue
                val mode = runCatching { Os.lstat(f.absolutePath).st_mode }.getOrNull() ?: continue
                when {
                    OsConstants.S_ISLNK(mode) -> {
                        val target = Os.readlink(f.absolutePath)
                        val entry = ZipArchiveEntry(rel)
                        entry.unixMode = UnixStatModes.LINK_FLAG or 0x1FF
                        val bytes = target.toByteArray(Charsets.UTF_8)
                        entry.size = bytes.size.toLong()
                        zos.putArchiveEntry(entry)
                        zos.write(bytes)
                        zos.closeArchiveEntry()
                    }
                    OsConstants.S_ISDIR(mode) -> stack.add(f to rel)
                    OsConstants.S_ISREG(mode) -> {
                        val entry = ZipArchiveEntry(f, rel)
                        entry.unixMode = mode and 0xFFF
                        zos.putArchiveEntry(entry)
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeArchiveEntry()
                    }
                }
            }
        }
    }

    private fun downloadWithResume(url: String, dest: File, onProgress: (Float) -> Unit) {
        val existing = if (dest.exists()) dest.length() else 0L
        val reqBuilder = Request.Builder().url(url)
        if (existing > 0L) reqBuilder.header("Range", "bytes=$existing-")
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                throw IllegalStateException("Download HTTP ${resp.code} from $url")
            }
            val append = resp.code == 206
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            val total = body.contentLength() + (if (append) existing else 0L)
            FileOutputStream(dest, append).use { out ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    var written = if (append) existing else 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
    }

    private fun verifySha256(file: File, expectedHex: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedHex.trim(), ignoreCase = true)) {
            throw SecurityException("SHA-256 mismatch: expected=$expectedHex actual=$actual")
        }
    }

    private fun extractRootfsArchive(
        archive: File,
        stagedUsr: File,
        stagedHome: File,
        isMinimalTermuxBootstrap: Boolean,
    ) {
        val symlinks = mutableListOf<Pair<String, String>>()
        ZipFile.builder().setFile(archive).get().use { zip ->
            val entries = zip.entries
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.trimStart('/')
                if (name.contains("..")) throw SecurityException("Zip path traversal: $name")
                if (isMinimalTermuxBootstrap && name == "SYMLINKS.txt") {
                    zip.getInputStream(entry).bufferedReader().forEachLine { line ->
                        val parts = line.split("←", limit = 2)
                        if (parts.size == 2) symlinks.add(parts[0] to parts[1])
                    }
                    continue
                }
                val target = when {
                    isMinimalTermuxBootstrap -> File(stagedUsr, name)
                    name.startsWith("usr/") -> File(stagedUsr, name.removePrefix("usr/"))
                    name.startsWith("home/") -> File(stagedHome, name.removePrefix("home/"))
                    else -> continue
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    if (entry.isUnixSymlink) {
                        val linkTarget = zip.getUnixSymlink(entry)
                        target.delete()
                        Os.symlink(linkTarget, target.absolutePath)
                    } else {
                        zip.getInputStream(entry).use { inp ->
                            FileOutputStream(target).use { out -> inp.copyTo(out) }
                        }
                        val unixMode = entry.unixMode
                        if (unixMode != 0) {
                            runCatching { Os.chmod(target.absolutePath, unixMode and 0xFFF) }
                        }
                    }
                }
            }
        }
        for ((targetPath, linkRel) in symlinks) {
            val linkFile = File(stagedUsr, linkRel.trimStart('.').trimStart('/'))
            linkFile.parentFile?.mkdirs()
            linkFile.delete()
            runCatching { Os.symlink(targetPath, linkFile.absolutePath) }
        }
    }

    private fun unpackBundledGlibc(stagedUsr: File) {
        val glibcDir = File(stagedUsr, "glibc").apply { mkdirs() }
        val input: InputStream = runCatching { context.assets.open("glibc-min-arm64.tar.xz") }.getOrNull() ?: return
        input.use { raw ->
            TarArchiveInputStream(XZInputStream(BufferedInputStream(raw))).use { tis ->
                while (true) {
                    val entry = tis.nextEntry ?: break
                    val rel = entry.name.removePrefix("./").removePrefix("glibc/").trimStart('/')
                    if (rel.isEmpty() || rel.contains("..")) continue
                    val out = File(glibcDir, rel)
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else if (entry.isSymbolicLink) {
                        out.parentFile?.mkdirs()
                        out.delete()
                        runCatching { Os.symlink(entry.linkName, out.absolutePath) }
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos -> tis.copyTo(fos) }
                        runCatching { Os.chmod(out.absolutePath, entry.mode and 0xFFF) }
                    }
                }
            }
        }
        val etcDir = File(glibcDir, "etc").apply { mkdirs() }
        File(etcDir, "nsswitch.conf").writeText("hosts: files dns\nnetworks: files\nprotocols: files\nservices: files\n")
        File(etcDir, "resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        File(etcDir, "hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
    }

    private fun installMinimalBootstrapPackages(pkg: String) {
        val pkgBin = File(prefixDir, "bin/pkg")
        if (!pkgBin.exists()) return
        _state.value = InstallerState.Running("Installing Node.js, Git & ripgrep", 0.93f)
        File(context.cacheDir, "apt/archives/partial").mkdirs()
        File(prefixDir, "var/cache/apt/archives/partial").mkdirs()
        val pb = ProcessBuilder(
            File(prefixDir, "bin/bash").absolutePath,
            "-lc",
            "DEBIAN_FRONTEND=noninteractive TERMUX_PKG_NO_MIRROR_SELECT=1 pkg update -y && DEBIAN_FRONTEND=noninteractive pkg install -y -o Dpkg::Options::=--force-confnew nodejs-lts git ripgrep openssl ca-certificates util-linux",
        ).redirectErrorStream(true)
        pb.environment().apply {
            put("PREFIX", prefixDir.absolutePath)
            put("HOME", homeDir.absolutePath)
            put("TMPDIR", File(prefixDir, "tmp").apply { mkdirs() }.absolutePath)
            put("PATH", "${File(prefixDir, "bin").absolutePath}:/system/bin")
            put("LD_LIBRARY_PATH", File(prefixDir, "lib").absolutePath)
            put("LD_PRELOAD", File(prefixDir, "lib/libtermux-exec.so").absolutePath)
            put("TERM", "xterm-256color")
            put("TERMUX_PKG_NO_MIRROR_SELECT", "1")
            val caFile = File(prefixDir, "etc/tls/cert.pem")
            if (caFile.exists()) {
                put("SSL_CERT_FILE", caFile.absolutePath)
                put("CURL_CA_BUNDLE", caFile.absolutePath)
            }
        }
        val proc = pb.start()
        proc.outputStream.close()
        proc.inputStream.bufferedReader().forEachLine { line ->
            logStore.append("apt", "[pkg] $line")
            logStore.append("bootstrap", "[pkg] $line")
        }
        val code = proc.waitFor()
        if (code != 0) throw IllegalStateException("Minimal bootstrap pkg install exited with $code for $pkg")
    }

    private fun mergeHomeWithoutClobberingWorkspaces(stagedHome: File, liveHome: File) {
        liveHome.mkdirs()
        stagedHome.listFiles()?.forEach { child ->
            if (child.name == "workspaces" || child.name == "toolchains" || child.name == "state") return@forEach
            val dest = File(liveHome, child.name)
            if (child.isDirectory) {
                child.copyRecursively(dest, overwrite = true)
            } else {
                child.copyTo(dest, overwrite = true)
            }
        }
    }

    private fun detectHostPageSize(): Long =
        runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(4096L)

    private fun queryUriSize(uri: Uri): Long = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    } catch (_: Exception) {
        -1L
    }

    companion object {
        const val MIN_FREE_DISK_BYTES = 2_500_000_000L

        internal fun verifyDirectoryElfAlignment(dir: File, requiredAlign: Long) {
            if (!dir.exists()) return
            dir.listFiles()?.forEach { f ->
                if (!f.isFile || f.length() < 64) return@forEach
                val align = readElf64MinLoadAlign(f) ?: return@forEach
                if (align < requiredAlign) {
                    throw IllegalStateException(
                        "Binary ${f.name} has PT_LOAD p_align=$align (< $requiredAlign) incompatible with 16 KB page-size device."
                    )
                }
            }
        }

        internal fun readElf64MinLoadAlign(file: File): Long? {
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val hdr = ByteArray(64)
                    if (raf.read(hdr) != 64) return null
                    // ELF64 little-endian magic + EI_CLASS=2 (ELFCLASS64)
                    if (hdr[0] != 0x7f.toByte() || hdr[1] != 'E'.code.toByte() ||
                        hdr[2] != 'L'.code.toByte() || hdr[3] != 'F'.code.toByte() || hdr[4] != 2.toByte()
                    ) {
                        return null
                    }
                    val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                    val phoff = bb.getLong(32)
                    val phentsize = bb.getShort(54).toInt() and 0xFFFF
                    val phnum = bb.getShort(56).toInt() and 0xFFFF
                    if (phentsize < 56 || phnum == 0) return null
                    var minAlign = Long.MAX_VALUE
                    val phdr = ByteArray(phentsize)
                    for (idx in 0 until phnum) {
                        raf.seek(phoff + idx.toLong() * phentsize)
                        if (raf.read(phdr) != phentsize) break
                        val pbb = ByteBuffer.wrap(phdr).order(ByteOrder.LITTLE_ENDIAN)
                        val pType = pbb.getInt(0)
                        if (pType == 1) { // PT_LOAD
                            val pAlign = pbb.getLong(48)
                            if (pAlign > 0 && pAlign < minAlign) minAlign = pAlign
                        }
                    }
                    if (minAlign == Long.MAX_VALUE) null else minAlign
                }
            }.getOrNull()
        }

        internal fun shouldExcludeFromBackup(
            relPath: String,
            includeSecrets: Boolean,
            includeWorkspaces: Boolean,
        ): Boolean {
            if (relPath.endsWith(".sock") ||
                relPath.contains("/.cache/") ||
                relPath.startsWith("usr/tmp/") ||
                relPath.startsWith("usr/var/cache/apt/archives/")
            ) {
                return true
            }
            if (!includeWorkspaces && (relPath == "home/workspaces" || relPath.startsWith("home/workspaces/"))) {
                return true
            }
            if (!includeSecrets) {
                val secretPatterns = listOf(
                    "/.ssh/",
                    "/.gnupg/",
                    "/.claude/.credentials.json",
                    "/.codex/auth.json",
                    "/.local/share/opencode/auth.json",
                    "/.config/gh/hosts.yml",
                    "home/state/secrets/",
                    "home/.config/t3code/secrets",
                )
                if (secretPatterns.any { relPath.contains(it) }) return true
            }
            return false
        }
    }

    private object UnixStatModes {
        const val LINK_FLAG = 40960
    }
}
