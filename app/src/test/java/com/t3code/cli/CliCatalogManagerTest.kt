package com.t3code.cli

import android.content.ContextWrapper
import com.t3code.diagnostics.LogStore
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CliCatalogManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun generatesClaudeWrapperWithLibraryPathAndBionicShims() {
        val root = tempFolder.root
        val ctx = object : ContextWrapper(null) {
            override fun getFilesDir(): File = root
            override fun getPackageName(): String = "com.t3code"
        }
        val mgr = CliCatalogManager(ctx, LogStore(ctx))
        mgr.ensureBionicShims()
        val installBase = File(mgr.toolchainsRoot, "claude-code/2.1.x").apply { mkdirs() }
        mgr.ensureClaudeWrapper(installBase)

        val wrapper = File(mgr.binDir, "claude")
        assertTrue(wrapper.isFile)
        val content = wrapper.readText()
        assertTrue(content.contains("--library-path"))
        assertTrue(content.contains("unset LD_PRELOAD"))
        assertTrue(content.contains("bionic-shims"))
        assertTrue(File(mgr.bionicShimsDir, "git").readText().contains("LD_PRELOAD="))
    }
}
