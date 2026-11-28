package com.t3code.cli

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SecretStoreTest {

    @Test
    fun upsertEnforcesSingleActivePerProtocolAndExposesSecrets() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("sec_test", Context.MODE_PRIVATE)
        val store = SecretStore(prefs)
        store.upsertProvider(
            ProviderProfile("1", "P1", ProviderProtocol.OPENAI_COMPATIBLE, "https://api.example.com", "key-alpha-123", "m1", isActive = true)
        )
        store.upsertProvider(
            ProviderProfile("2", "P2", ProviderProtocol.OPENAI_COMPATIBLE, "https://api2.example.com", "key-beta-456", "m2", isActive = true)
        )

        val active = store.activeProvider(ProviderProtocol.OPENAI_COMPATIBLE)
        assertEquals("2", active?.id)
        assertTrue(store.allSecretValues().containsAll(listOf("key-alpha-123", "key-beta-456")))
        store.deleteProvider("1")
        assertEquals(1, store.listProviders().size)
    }
}
