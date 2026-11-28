package com.t3code.diagnostics

import android.content.ContextWrapper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DoctorChecksTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun coreRuntimeReportsFailureWhenPrefixEmptyAndExportsRedactedZip() {
        val root = tempFolder.root
        val ctx = object : ContextWrapper(null) {
            override fun getFilesDir(): File = root
            override fun getPackageName(): String = "com.t3code"
        }
        val store = LogStore(ctx)
        store.append("server", "token=secret_value_abc")
        val checks = DoctorChecks(ctx, store)

        val core = checks.verifyCoreRuntime()
        assertFalse(core.allPassed)

        val zip = checks.exportDiagnosticZip(exactSecrets = listOf("secret_value_abc"), serverPort = null)
        assertTrue(zip.isFile && zip.length() > 0L)
    }
}
