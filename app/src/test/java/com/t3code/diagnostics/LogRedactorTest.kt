package com.t3code.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {

    @Test
    fun redactsExactSecretsAndTokenPatterns() {
        val raw = "Authorization: Bearer mytoken123456 key=sk-ant-1234567890abcdef custom=my_custom_provider_secret ?code=oauth_code_999"
        val scrubbed = LogRedactor.redact(raw, exactSecrets = listOf("my_custom_provider_secret"))
        assertFalse(scrubbed.contains("mytoken123456"))
        assertFalse(scrubbed.contains("sk-ant-1234567890abcdef"))
        assertFalse(scrubbed.contains("my_custom_provider_secret"))
        assertFalse(scrubbed.contains("oauth_code_999"))
        assertTrue(scrubbed.contains("[REDACTED]"))
        assertTrue(scrubbed.contains("[REDACTED_SECRET]"))
    }
}
