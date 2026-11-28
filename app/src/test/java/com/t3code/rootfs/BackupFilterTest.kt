package com.t3code.rootfs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFilterTest {

    @Test
    fun excludesCachesWorkspacesAndSecretsByDefault() {
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("usr/tmp/foo", includeSecrets = false, includeWorkspaces = false))
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("home/.cache/npm", includeSecrets = false, includeWorkspaces = false))
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("home/workspaces/myrepo/a.ts", includeSecrets = false, includeWorkspaces = false))
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("home/.ssh/id_ed25519", includeSecrets = false, includeWorkspaces = false))
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("home/.claude/.credentials.json", includeSecrets = false, includeWorkspaces = false))
        assertTrue(RootfsProvisioner.shouldExcludeFromBackup("home/state/secrets/key.json", includeSecrets = false, includeWorkspaces = false))
    }

    @Test
    fun includesSecretsAndWorkspacesWhenRequested() {
        assertFalse(RootfsProvisioner.shouldExcludeFromBackup("home/workspaces/myrepo/a.ts", includeSecrets = false, includeWorkspaces = true))
        assertFalse(RootfsProvisioner.shouldExcludeFromBackup("home/.ssh/id_ed25519", includeSecrets = true, includeWorkspaces = false))
        assertFalse(RootfsProvisioner.shouldExcludeFromBackup("usr/bin/node", includeSecrets = false, includeWorkspaces = false))
    }
}
