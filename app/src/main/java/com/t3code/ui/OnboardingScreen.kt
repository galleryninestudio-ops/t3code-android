package com.t3code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.t3code.rootfs.BootstrapSource
import com.t3code.rootfs.InstallerState

@Composable
fun OnboardingScreen(
    installerState: InstallerState,
    hasDiskSpace: Boolean,
    onInstall: (BootstrapSource) -> Unit,
    onPickZipBackup: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    var showAdvanced by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("T3 Code Android Setup", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Install the local Termux Linux runtime (Node >= 22, Git, ripgrep, glibc) to run t3code directly on this device.")

        if (!hasDiskSpace) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Warning: Less than 2.5 GB of free internal storage detected. Free up space before installing.",
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        when (installerState) {
            is InstallerState.Idle, is InstallerState.Error -> {
                if (installerState is InstallerState.Error) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text("Error: ${installerState.message}", modifier = Modifier.padding(12.dp))
                    }
                }
                Button(
                    onClick = { onInstall(BootstrapSource.DefaultCoreRootfs()) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = hasDiskSpace,
                ) {
                    Text("Install Environment (Recommended)")
                }

                OutlinedButton(
                    onClick = onRequestBatteryExemption,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Allow Unrestricted Background Battery")
                }

                TextButton(onClick = { showAdvanced = !showAdvanced }) {
                    Text(if (showAdvanced) "Hide Advanced Options" else "Advanced Options (Minimal Bootstrap / Restore ZIP)")
                }

                if (showAdvanced) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onInstall(BootstrapSource.MinimalTermuxBootstrap()) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Minimal Bootstrap")
                        }
                        OutlinedButton(
                            onClick = onPickZipBackup,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Restore ZIP")
                        }
                    }
                }

                TextButton(onClick = onOpenDiagnostics) {
                    Text("Open Logs & Diagnostics")
                }
            }

            is InstallerState.Running -> {
                Text(installerState.step, fontWeight = FontWeight.Medium)
                LinearProgressIndicator(
                    progress = { installerState.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text("Keep the app open while staging and relocating binaries.")
            }

            is InstallerState.Ready -> {
                Text("Environment ready (${installerState.manifest.applicationId}). Starting server...")
            }
        }
    }
}
