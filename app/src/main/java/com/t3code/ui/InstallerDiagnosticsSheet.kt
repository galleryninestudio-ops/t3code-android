package com.t3code.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.t3code.cli.PendingDeviceCode
import com.t3code.cli.PendingStdinPrompt
import com.t3code.diagnostics.DoctorResult
import java.io.File

@Composable
fun InstallerDiagnosticsSheet(
    streams: Map<String, List<String>>,
    doctorResult: DoctorResult?,
    staleGitLocks: List<File>,
    phantomKillDetected: Boolean,
    pendingPrompt: PendingStdinPrompt?,
    pendingDeviceCode: PendingDeviceCode?,
    onRunDoctor: () -> Unit,
    onExportDiagnosticZip: () -> Unit,
    onRepairRuntime: () -> Unit,
    onConfirmCleanLocks: () -> Unit,
    onDismissLocks: () -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onCopyDeviceCode: (String, String?) -> Unit,
    onDismissDeviceCode: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    var activeStream by remember { mutableStateOf("bootstrap") }
    var promptInput by remember { mutableStateOf("") }
    val streamNames = listOf("bootstrap", "apt", "server", "cli", "webview")
    val cardShape = RoundedCornerShape(12.dp)
    val buttonShape = RoundedCornerShape(8.dp)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = T3Colors.Background,
        contentColor = T3Colors.Foreground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (onBack != null) Modifier.systemBarsPadding() else Modifier)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Logs & Diagnostics", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
                if (onBack != null) {
                    TextButton(onClick = onBack) {
                        Text("Back to Setup", color = T3Colors.UpdateText)
                    }
                }
            }

            if (phantomKillDetected) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.WarningSurface,
                    border = BorderStroke(1.dp, T3Colors.WarningBorder),
                ) {
                    Text(
                        "Previous process terminated with SIGKILL. On Android 12+, enable Developer Options -> Disable child process restrictions if background builds are killed.",
                        color = T3Colors.WarningText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (staleGitLocks.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.Card,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Detected ${staleGitLocks.size} stale Git lock file(s):", fontWeight = FontWeight.SemiBold)
                        staleGitLocks.take(3).forEach {
                            Text(it.name, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = T3Colors.ForegroundMuted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onConfirmCleanLocks,
                                shape = buttonShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = T3Colors.ProminentAction,
                                    contentColor = T3Colors.ProminentActionForeground,
                                ),
                            ) { Text("Remove Stale Locks") }
                            TextButton(onClick = onDismissLocks) { Text("Keep", color = T3Colors.ForegroundMuted) }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRunDoctor,
                    shape = buttonShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = T3Colors.ProminentAction,
                        contentColor = T3Colors.ProminentActionForeground,
                    ),
                ) { Text("Verify Runtime", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = onExportDiagnosticZip,
                    shape = buttonShape,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) { Text("Export ZIP", fontSize = 12.sp, color = T3Colors.Foreground) }
                OutlinedButton(
                    onClick = onRepairRuntime,
                    shape = buttonShape,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) { Text("Reinstall", fontSize = 12.sp, color = T3Colors.Foreground) }
            }

            if (doctorResult != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.Card,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        doctorResult.checks.forEach { item ->
                            Text(
                                text = "${if (item.passed) "[OK]" else "[FAIL]"} ${item.name}: ${item.detail}",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (item.passed) T3Colors.SuccessText else T3Colors.DangerText,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                streamNames.forEach { s ->
                    FilterChip(
                        selected = activeStream == s,
                        onClick = { activeStream = s },
                        label = { Text(s, fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = T3Colors.CardElevated,
                            selectedLabelColor = T3Colors.Foreground,
                            containerColor = T3Colors.Card,
                            labelColor = T3Colors.ForegroundMuted,
                        ),
                    )
                }
            }

            val lines = streams[activeStream].orEmpty()
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = cardShape,
                color = T3Colors.Screen,
                border = BorderStroke(1.dp, T3Colors.BorderCard),
            ) {
                if (lines.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "No log lines yet in '$activeStream'",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = T3Colors.ForegroundSubtle,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        items(lines) { line ->
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = T3Colors.ForegroundMuted,
                            )
                        }
                    }
                }
            }
        }
    }

    if (pendingPrompt != null) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = T3Colors.Card,
            titleContentColor = T3Colors.Foreground,
            textContentColor = T3Colors.ForegroundMuted,
            title = { Text("Setup Input Required") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pendingPrompt.promptLine)
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it },
                        label = { Text("Response") },
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val v = promptInput
                    promptInput = ""
                    onSubmitPrompt(v)
                }) { Text("Send") }
            },
        )
    }

    if (pendingDeviceCode != null) {
        AlertDialog(
            onDismissRequest = onDismissDeviceCode,
            containerColor = T3Colors.Card,
            titleContentColor = T3Colors.Foreground,
            textContentColor = T3Colors.ForegroundMuted,
            title = { Text("Device Sign-In Code") },
            text = { Text("Code: ${pendingDeviceCode.code}") },
            confirmButton = {
                Button(onClick = { onCopyDeviceCode(pendingDeviceCode.code, pendingDeviceCode.url) }) {
                    Text("Copy & Open Browser")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeviceCode) { Text("Close") }
            },
        )
    }
}
