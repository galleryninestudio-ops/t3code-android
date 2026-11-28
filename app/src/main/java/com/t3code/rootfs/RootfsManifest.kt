package com.t3code.rootfs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Persisted inside `$PREFIX/etc/rootfs_manifest.json` to track rootfs schema compatibility,
 * target application ID, and ELF page alignment across APK upgrades.
 */
@Serializable
data class RootfsManifest(
    @SerialName("rootfs_schema_version")
    val rootfsSchemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val abi: String = "arm64-v8a",
    val applicationId: String,
    val bootstrapSource: String,
    val t3codeVersion: String,
    val elfPageSizeKb: Int,
    val installedAtEpochMs: Long,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val RELATIVE_PATH = "etc/rootfs_manifest.json"
    }
}
