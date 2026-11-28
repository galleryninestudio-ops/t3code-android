package com.t3code.cli

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ProviderProtocol {
    ANTHROPIC_COMPATIBLE,
    OPENAI_COMPATIBLE,
}

@Serializable
data class ProviderProfile(
    val id: String,
    val name: String,
    val protocol: ProviderProtocol,
    val baseUrl: String,
    val apiKey: String,
    val defaultModel: String,
    val isActive: Boolean = false,
)

/**
 * Android Keystore-backed custom provider store (`EncryptedSharedPreferences`).
 */
class SecretStore(
    private val prefs: SharedPreferences,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun listProviders(): List<ProviderProfile> {
        val raw = prefs.getString(KEY_PROVIDERS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ProviderProfile>>(raw) }.getOrDefault(emptyList())
    }

    fun upsertProvider(profile: ProviderProfile) {
        val existing = listProviders().filterNot { it.id == profile.id }.toMutableList()
        val updated = if (profile.isActive) {
            existing.map {
                if (it.protocol == profile.protocol) it.copy(isActive = false) else it
            }.toMutableList()
        } else {
            existing
        }
        updated += profile
        prefs.edit().putString(KEY_PROVIDERS, json.encodeToString(updated)).apply()
    }

    fun deleteProvider(id: String) {
        val updated = listProviders().filterNot { it.id == id }
        prefs.edit().putString(KEY_PROVIDERS, json.encodeToString(updated)).apply()
    }

    fun activeProvider(protocol: ProviderProtocol): ProviderProfile? =
        listProviders().firstOrNull { it.protocol == protocol && it.isActive }
            ?: listProviders().firstOrNull { it.protocol == protocol }

    fun allSecretValues(): List<String> =
        listProviders().mapNotNull { it.apiKey.takeIf { key -> key.isNotBlank() } }

    fun exportAsJson(): String = json.encodeToString(listProviders())

    companion object {
        private const val PREF_FILE = "t3code_keystore_secrets"
        private const val KEY_PROVIDERS = "provider_profiles_v1"

        fun create(context: Context): SecretStore {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val encrypted = EncryptedSharedPreferences.create(
                context,
                PREF_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            return SecretStore(encrypted)
        }
    }
}
