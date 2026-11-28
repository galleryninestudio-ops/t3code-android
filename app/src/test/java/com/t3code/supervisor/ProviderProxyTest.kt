package com.t3code.supervisor

import android.content.Context
import com.t3code.cli.ProviderProfile
import com.t3code.cli.ProviderProtocol
import com.t3code.cli.SecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProviderProxyTest {

    @Test
    fun validatesInboundProxyTokenAndResolvesActiveRoute() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("proxy_test", Context.MODE_PRIVATE)
        val store = SecretStore(prefs)
        store.upsertProvider(
            ProviderProfile(
                id = "p1",
                name = "OpenRouter",
                protocol = ProviderProtocol.ANTHROPIC_COMPATIBLE,
                baseUrl = "https://openrouter.ai/api",
                apiKey = "sk-or-secret-123456",
                defaultModel = "claude-3.7-sonnet",
                isActive = true,
            )
        )

        assertTrue(ProviderProxy.validateInboundAuth(mapOf("x-api-key" to "tok123"), "tok123"))
        assertTrue(ProviderProxy.validateInboundAuth(mapOf("Authorization" to "Bearer tok123"), "tok123"))
        assertFalse(ProviderProxy.validateInboundAuth(mapOf("Authorization" to "Bearer wrong"), "tok123"))

        val resolved = ProviderProxy.resolveTargetRoute("/p/anthropic/v1/messages", store)
        assertNotNull(resolved)
        assertEquals("https://openrouter.ai/api", resolved?.baseUrl)
        assertEquals("/v1/messages", resolved?.suffixPath)
        assertEquals("sk-or-secret-123456", resolved?.apiKey)
    }
}
