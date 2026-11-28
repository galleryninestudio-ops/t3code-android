package com.t3code.cli

import com.t3code.diagnostics.LogStore
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CliCatalogManagerTest {

    @Test
    fun generatesClaudeWrapperWithLibraryPathAndBionicShims() {
        val ctx = RuntimeEnvironment.getApplication()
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
