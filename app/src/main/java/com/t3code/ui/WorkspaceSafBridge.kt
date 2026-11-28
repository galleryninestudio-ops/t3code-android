package com.t3code.ui

import android.content.Context
import android.net.Uri
import android.system.Os
import androidx.documentfile.provider.DocumentFile
import com.t3code.diagnostics.LogStore
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Handles SAF workspace import/export into app-internal POSIX storage (`files/home/workspaces/`),
 * rejecting non-POSIX `/sdcard` execution paths and enforcing zip-slip validation.
 */
class WorkspaceSafBridge(
    private val context: Context,
    private val logStore: LogStore,
) {
    val workspacesRoot: File = File(context.filesDir, "home/workspaces").apply { mkdirs() }

    fun importArchive(uri: Uri, projectName: String, isTarGz: Boolean): Result<File> {
        val safeName = sanitizeProjectName(projectName)
        val destDir = File(workspacesRoot, safeName).apply { mkdirs() }
        val tmpArchive = File(context.cacheDir, "import_${System.currentTimeMillis()}.tmp")
        return try {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(tmpArchive).use { out -> inp.copyTo(out) }
            } ?: return Result.failure(IllegalStateException("Could not open selected archive"))

            if (isTarGz) {
                extractTarGzSafe(tmpArchive, destDir)
            } else {
                extractZipSafe(tmpArchive, destDir)
            }
            logStore.append("webview", "Imported workspace archive into ${destDir.absolutePath}")
            Result.success(destDir)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            tmpArchive.delete()
        }
    }

    fun importFolder(treeUri: Uri): Result<File> {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return Result.failure(IllegalArgumentException("Invalid folder URI"))
        val name = sanitizeProjectName(doc.name ?: "workspace_${System.currentTimeMillis()}")
        val destDir = File(workspacesRoot, name).apply { mkdirs() }
        return try {
            copyDocumentTree(doc, destDir)
            logStore.append("webview", "Imported workspace folder into ${destDir.absolutePath}")
            Result.success(destDir)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun exportWorkspaceZip(projectName: String, destUri: Uri): Result<Unit> {
        val safeName = sanitizeProjectName(projectName)
        val sourceDir = File(workspacesRoot, safeName)
        if (!sourceDir.isDirectory) {
            return Result.failure(IllegalArgumentException("Workspace '$safeName' not found"))
        }
        return try {
            val out = context.contentResolver.openOutputStream(destUri)
                ?: return Result.failure(IllegalStateException("Cannot write destination URI"))
            out.use { rawOut ->
                ZipArchiveOutputStream(rawOut).use { zos ->
                    sourceDir.walkTopDown().forEach { f ->
                        if (f == sourceDir) return@forEach
                        val rel = f.relativeTo(sourceDir).path.replace('\\', '/')
                        if (f.isDirectory) return@forEach
                        val entry = ZipArchiveEntry(f, rel)
                        zos.putArchiveEntry(entry)
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeArchiveEntry()
                    }
                }
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun copyDocumentTree(dir: DocumentFile, destDir: File) {
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (name.contains("..") || name.contains('/')) continue
            if (child.isDirectory) {
                val sub = File(destDir, name).apply { mkdirs() }
                copyDocumentTree(child, sub)
            } else if (child.isFile) {
                val outFile = File(destDir, name)
                context.contentResolver.openInputStream(child.uri)?.use { inp ->
                    FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                }
                if (name.endsWith(".sh") || !name.contains('.')) {
                    runCatching { Os.chmod(outFile.absolutePath, 0x1ED) }
                }
            }
        }
    }

    companion object {
        internal fun sanitizeProjectName(raw: String): String =
            raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "project" }

        internal fun validateSafePath(destRoot: File, entryName: String): File {
            val resolved = File(destRoot, entryName).canonicalFile
            val rootCanonical = destRoot.canonicalFile
            if (!resolved.path.startsWith(rootCanonical.path + File.separator) && resolved != rootCanonical) {
                throw SecurityException("Blocked zip-slip entry: $entryName")
            }
            return resolved
        }

        internal fun isUnsupportedSdcardPath(path: String): Boolean =
            path.startsWith("/sdcard/") || path.startsWith("/storage/emulated/")

        internal fun extractZipSafe(zipFile: File, destRoot: File) {
            ZipFile.builder().setFile(zipFile).get().use { zip ->
                val entries = zip.entries
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val out = validateSafePath(destRoot, entry.name)
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { inp ->
                            FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                        }
                        val mode = entry.unixMode
                        if (mode != 0) {
                            runCatching { Os.chmod(out.absolutePath, mode and 0xFFF) }
                        } else if (out.name.endsWith(".sh")) {
                            runCatching { Os.chmod(out.absolutePath, 0x1ED) }
                        }
                    }
                }
            }
        }

        internal fun extractTarGzSafe(tarGzFile: File, destRoot: File) {
            TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(tarGzFile.inputStream()))).use { tis ->
                while (true) {
                    val entry = tis.nextEntry ?: break
                    val out = validateSafePath(destRoot, entry.name)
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
    }
}
