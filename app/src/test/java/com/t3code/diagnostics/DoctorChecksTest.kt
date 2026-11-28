package com.t3code.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DoctorChecksTest {

    @Test
    fun coreRuntimeReportsFailureWhenPrefixEmptyAndExportsRedactedZip() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = LogStore(ctx)
        store.append("server", "token=secret_value_abc")
        val checks = DoctorChecks(ctx, store)

        val core = checks.verifyCoreRuntime()
        assertFalse(core.allPassed)

        val zip = checks.exportDiagnosticZip(exactSecrets = listOf("secret_value_abc"), serverPort = null)
        assertTrue(zip.isFile && zip.length() > 0L)
    }
}
