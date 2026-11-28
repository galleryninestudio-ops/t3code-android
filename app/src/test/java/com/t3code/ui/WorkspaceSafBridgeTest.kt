package com.t3code.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceSafBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun blocksZipSlipTraversalAndDetectsSdcardPaths() {
        val dest = tempFolder.newFolder("workspace")
        var threw = false
        try {
            WorkspaceSafBridge.validateSafePath(dest, "../../evil.txt")
        } catch (_: SecurityException) {
            threw = true
        }
        assertTrue(threw)

        val safe = WorkspaceSafBridge.validateSafePath(dest, "src/main.ts")
        assertEquals(File(dest, "src/main.ts").canonicalPath, safe.canonicalPath)
        assertTrue(WorkspaceSafBridge.isUnsupportedSdcardPath("/sdcard/Download/repo"))
        assertFalse(WorkspaceSafBridge.isUnsupportedSdcardPath("/data/data/com.t3code/files/home/workspaces/repo"))
    }
}
