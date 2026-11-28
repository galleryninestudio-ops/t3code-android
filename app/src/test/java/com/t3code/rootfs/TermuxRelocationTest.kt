package com.t3code.rootfs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TermuxRelocationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rewritesComTermuxAndPreservesTermuxamSuffix() {
        val input = "/data/data/com.termux/files/usr/bin/sh\nexec app_process / com.termux.termuxam.Am\n"
        val out = String(TermuxRelocation.rewriteBytes(input.toByteArray(), "com.t3code"))
        assertEquals(
            "/data/data/com.t3code/files/usr/bin/sh\nexec app_process / com.termux.termuxam.Am\n",
            out,
        )
    }

    @Test
    fun pathsOnlyRewritesOnlyAfterSlashAndSupportsAntigemMigration() {
        val input = "package com.termux.demo;\npath=/data/data/com.termux/files\nantigem=/data/data/ai.antigem/files\n"
        val out = String(
            TermuxRelocation.rewriteBytes(
                input.toByteArray(),
                "dev.t3code",
                pathsOnly = true,
                releasePaths = true,
            )
        )
        assertTrue(out.contains("package com.termux.demo;"))
        assertTrue(out.contains("/data/data/dev.t3code/files"))
        assertFalse(out.contains("/data/data/ai.antigem/files"))
    }

    @Test
    fun skipsExtensionsAndGitObjectsWhilePatchingGitConfig() {
        val root = tempFolder.newFolder("tree")
        val gitDir = File(root, ".git").apply { mkdirs() }
        val gitConfig = File(gitDir, "config").apply { writeText("url = /data/data/com.termux/repo") }
        val gitIdx = File(gitDir, "index").apply { writeText("/data/data/com.termux/index") }
        val apk = File(root, "app.apk").apply { writeText("/data/data/com.termux/apk") }
        val script = File(root, "run.sh").apply { writeText("#!/data/data/com.termux/files/usr/bin/sh") }

        val stats = TermuxRelocation.relocateTree(root, "com.t3code")
        assertTrue(stats.patchedFiles >= 2)
        assertEquals("url = /data/data/com.t3code/repo", gitConfig.readText())
        assertEquals("/data/data/com.termux/index", gitIdx.readText())
        assertEquals("/data/data/com.termux/apk", apk.readText())
        assertEquals("#!/data/data/com.t3code/files/usr/bin/sh", script.readText())
        assertArrayEquals("com.t3code".toByteArray(), "com.t3code".toByteArray())
    }

    @Test
    fun relocatesMultiChunkBinaryWithoutShiftingSubsequentBytes() {
        val root = tempFolder.newFolder("multichunk")
        val bin = File(root, "libsample.so")
        val size = 1024 * 1024 + 123
        val data = ByteArray(size) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val marker1 = "/data/data/com.termux/files/usr/lib".toByteArray()
        val marker2 = "/data/data/com.termux/files/usr/etc".toByteArray()
        val off1 = 0x50575
        val off2 = 0xe7a5c
        System.arraycopy(marker1, 0, data, off1, marker1.size)
        System.arraycopy(marker2, 0, data, off2, marker2.size)
        bin.writeBytes(data)

        val stats = TermuxRelocation.relocateTree(root, "dev.t3code")
        assertEquals(1, stats.patchedFiles)

        val expected = data.copyOf()
        val patched1 = "/data/data/dev.t3code/files/usr/lib".toByteArray()
        val patched2 = "/data/data/dev.t3code/files/usr/etc".toByteArray()
        System.arraycopy(patched1, 0, expected, off1, patched1.size)
        System.arraycopy(patched2, 0, expected, off2, patched2.size)
        assertArrayEquals(expected, bin.readBytes())
    }
}
