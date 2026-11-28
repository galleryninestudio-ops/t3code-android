package com.t3code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
) {
    var activeStream by remember { mutableStateOf("server") }
    var promptInput by remember { mutableStateOf("") }
    val streamNames = listOf("bootstrap", "apt", "server", "cli", "webview")

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Logs & Diagnostics", fontSize = 18.sp, fontWeight = FontWeight.Bold)

        if (phantomKillDetected) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Previous process terminated with SIGKILL. On Android 12+, enable Developer Options -> Disable child process restrictions if background builds are killed.",
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        if (staleGitLocks.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Detected ${staleGitLocks.size} stale Git lock file(s):", fontWeight = FontWeight.SemiBold)
                    staleGitLocks.take(3).forEach { Text(it.name, fontFamily = FontFamily.Monospace) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onConfirmCleanLocks) { Text("Remove Stale Locks") }
                        TextButton(onClick = onDismissLocks) { Text("Keep") }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRunDoctor) { Text("Verify Runtime") }
            OutlinedButton(onClick = onExportDiagnosticZip) { Text("Export ZIP") }
            OutlinedButton(onClick = onRepairRuntime) { Text("Repair") }
        }

        if (doctorResult != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    doctorResult.checks.forEach { item ->
                        Text("${if (item.passed) "[OK]" else "[FAIL]"} ${item.name}: ${item.detail}", fontSize = 12.sp)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            streamNames.forEach { s ->
                FilterChip(
                    selected = activeStream == s,
                    onClick = { activeStream = s },
                    label = { Text(s) },
                )
            }
        }

        val lines = streams[activeStream].orEmpty()
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(lines) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }

    if (pendingPrompt != null) {
        AlertDialog(
            onDismissRequest = {},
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
