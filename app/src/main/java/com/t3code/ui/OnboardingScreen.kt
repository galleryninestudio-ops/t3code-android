package com.t3code.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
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
    val cardShape = RoundedCornerShape(12.dp)
    val buttonShape = RoundedCornerShape(10.dp)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = T3Colors.Background,
        contentColor = T3Colors.Foreground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                T3LogoMark(size = 48.dp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "T3 Code",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = T3Colors.Foreground,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(T3Colors.UpdateSurface)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "ANDROID",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                color = T3Colors.UpdateText,
                            )
                        }
                    }
                    Text(
                        text = "Standalone on-device coding workspace",
                        fontSize = 13.sp,
                        color = T3Colors.ForegroundMuted,
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                color = T3Colors.Card,
                border = BorderStroke(1.dp, T3Colors.BorderCard),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "LOCAL ENGINE RUNTIME",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = T3Colors.ForegroundSubtle,
                    )
                    RuntimeSpecRow("Node.js LTS, Git & ripgrep", "Termux ARM64 runtime")
                    RuntimeSpecRow("t3code Server & Web UI", "Embedded 127.0.0.1 studio")
                    RuntimeSpecRow("glibc Agent Isolation", "Claude, Codex & OpenCode ready")
                }
            }

            if (!hasDiskSpace) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.WarningSurface,
                    border = BorderStroke(1.dp, T3Colors.WarningBorder),
                ) {
                    Text(
                        text = "Less than 2.5 GB of free internal storage detected. Free up space before installing.",
                        color = T3Colors.WarningText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            when (installerState) {
                is InstallerState.Idle, is InstallerState.Error -> {
                    if (installerState is InstallerState.Error) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = cardShape,
                            color = T3Colors.DangerSurface,
                            border = BorderStroke(1.dp, T3Colors.DangerBorder),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Setup failed",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = T3Colors.DangerText,
                                )
                                Text(
                                    text = installerState.message,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = T3Colors.DangerText.copy(alpha = 0.9f),
                                )
                            }
                        }
                    }

                    Button(
                        onClick = { onInstall(BootstrapSource.MinimalTermuxBootstrap()) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        enabled = hasDiskSpace,
                        shape = buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = T3Colors.ProminentAction,
                            contentColor = T3Colors.ProminentActionForeground,
                            disabledContainerColor = T3Colors.CardElevated,
                            disabledContentColor = T3Colors.ForegroundSubtle,
                        ),
                    ) {
                        Text(
                            text = if (installerState is InstallerState.Error) "Retry Environment Setup" else "Install Environment & Launch T3 Code",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = onRequestBatteryExemption,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = buttonShape,
                        border = BorderStroke(1.dp, T3Colors.BorderCard),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = T3Colors.Card,
                            contentColor = T3Colors.Foreground,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BatteryChargingFull,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                        Text("Allow Unrestricted Background Battery", fontSize = 13.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showAdvanced = !showAdvanced }) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                tint = T3Colors.ForegroundMuted,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                text = if (showAdvanced) "Hide Advanced" else "Advanced / Backup",
                                color = T3Colors.ForegroundMuted,
                                fontSize = 13.sp,
                            )
                        }
                        TextButton(onClick = onOpenDiagnostics) {
                            Icon(
                                imageVector = Icons.Outlined.Terminal,
                                contentDescription = null,
                                tint = T3Colors.UpdateText,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                text = "Logs & Diagnostics",
                                color = T3Colors.UpdateText,
                                fontSize = 13.sp,
                            )
                        }
                    }

                    if (showAdvanced) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = cardShape,
                            color = T3Colors.Card,
                            border = BorderStroke(1.dp, T3Colors.BorderCard),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "ALTERNATIVE SOURCES",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = T3Colors.ForegroundSubtle,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = onPickZipBackup,
                                        modifier = Modifier.weight(1f),
                                        shape = buttonShape,
                                        border = BorderStroke(1.dp, T3Colors.BorderCard),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = T3Colors.CardElevated,
                                            contentColor = T3Colors.Foreground,
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.FolderZip,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.size(6.dp))
                                        Text("Restore ZIP", fontSize = 13.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { onInstall(BootstrapSource.DefaultCoreRootfs()) },
                                        modifier = Modifier.weight(1f),
                                        shape = buttonShape,
                                        border = BorderStroke(1.dp, T3Colors.BorderCard),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = T3Colors.CardElevated,
                                            contentColor = T3Colors.ForegroundMuted,
                                        ),
                                    ) {
                                        Text("Release Archive", fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                is InstallerState.Running -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = cardShape,
                        color = T3Colors.Card,
                        border = BorderStroke(1.dp, T3Colors.BorderCard),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = installerState.step,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = T3Colors.Foreground,
                                )
                                Text(
                                    text = "${(installerState.progress * 100).toInt()}%",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = T3Colors.Primary,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { installerState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = T3Colors.Primary,
                                trackColor = T3Colors.CardElevated,
                                strokeCap = StrokeCap.Round,
                            )
                            Text(
                                text = "Keep T3 Code open while downloading, relocating binaries, and installing Node.js.",
                                fontSize = 12.sp,
                                color = T3Colors.ForegroundMuted,
                            )
                        }
                    }

                    TextButton(onClick = onOpenDiagnostics) {
                        Icon(
                            imageVector = Icons.Outlined.Terminal,
                            contentDescription = null,
                            tint = T3Colors.UpdateText,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text("View Live Install Logs", color = T3Colors.UpdateText, fontSize = 13.sp)
                    }
                }

                is InstallerState.Ready -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = cardShape,
                        color = T3Colors.Card,
                        border = BorderStroke(1.dp, T3Colors.BorderCard),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = T3Colors.SuccessText,
                            )
                            Text(
                                text = "Environment ready (${installerState.manifest.applicationId}). Launching workspace...",
                                fontSize = 13.sp,
                                color = T3Colors.Foreground,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimeSpecRow(title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = T3Colors.Foreground)
        Text(
            text = subtitle,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = T3Colors.ForegroundMuted,
        )
    }
}
