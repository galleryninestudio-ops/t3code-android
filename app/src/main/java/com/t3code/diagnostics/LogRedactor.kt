package com.t3code.diagnostics

/**
 * Scrubs both exact secret strings (from Android Keystore, proxy/bridge tokens, one-time-token)
 * and common token/API-key regex patterns before copying or exporting diagnostic logs.
 */
object LogRedactor {

    private val PATTERNS = listOf(
        Regex("(?i)(Bearer\\s+)[A-Za-z0-9._\\-+/=]{8,}") to "$1[REDACTED]",
        Regex("sk-[A-Za-z0-9_-]{16,}") to "[REDACTED_SK]",
        Regex("AIza[0-9A-Za-z_-]{20,}") to "[REDACTED_GOOGLE_KEY]",
        Regex("ghp_[A-Za-z0-9]{20,}") to "[REDACTED_GH_TOKEN]",
        Regex("gho_[A-Za-z0-9]{20,}") to "[REDACTED_GH_OAUTH]",
        Regex("xox[baprs]-[A-Za-z0-9-]+") to "[REDACTED_SLACK_TOKEN]",
        Regex("(?i)([?&](?:code|token|state|api_key|key)=)[^&\\s]+") to "$1[REDACTED]",
    )

    fun redact(text: String, exactSecrets: Collection<String> = emptyList()): String {
        var out = text
        for (secret in exactSecrets) {
            if (secret.length >= 6) {
                out = out.replace(secret, "[REDACTED_SECRET]")
            }
        }
        for ((regex, replacement) in PATTERNS) {
            out = regex.replace(out, replacement)
        }
        return out
    }
}
