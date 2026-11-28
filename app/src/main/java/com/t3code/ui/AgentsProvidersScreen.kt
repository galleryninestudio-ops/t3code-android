package com.t3code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.t3code.cli.CliCatalogEntry
import com.t3code.cli.InstalledToolchainRecord
import com.t3code.cli.ProviderProfile
import com.t3code.cli.ProviderProtocol
import java.util.UUID

@Composable
fun AgentsProvidersScreen(
    catalog: List<CliCatalogEntry>,
    installed: Map<String, InstalledToolchainRecord>,
    providers: List<ProviderProfile>,
    onInstallAgent: (CliCatalogEntry) -> Unit,
    onRollbackAgent: (String) -> Unit,
    onLoginAgent: (CliCatalogEntry) -> Unit,
    onSaveProvider: (ProviderProfile) -> Unit,
    onDeleteProvider: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var isAnthropic by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("CLI Coding Agents", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        for (entry in catalog) {
            val rec = installed[entry.id]
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(entry.displayName, fontWeight = FontWeight.SemiBold)
                    Text(if (rec != null) "Installed: ${rec.version}" else "Not installed (target: ${entry.pinnedVersion})")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onInstallAgent(entry) }) {
                            Text(if (rec == null) "Install" else "Update")
                        }
                        if (rec != null) {
                            OutlinedButton(onClick = { onLoginAgent(entry) }) {
                                Text("Sign In")
                            }
                            TextButton(onClick = { onRollbackAgent(entry.id) }) {
                                Text("Rollback")
                            }
                        }
                    }
                }
            }
        }

        Text("Custom Providers (Android Keystore)", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        for (p in providers) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${p.name} (${p.protocol.name})", fontWeight = FontWeight.SemiBold)
                        Text("${p.baseUrl} • model=${p.defaultModel}")
                        if (p.isActive) Text("ACTIVE via ProviderProxy", fontWeight = FontWeight.Medium)
                    }
                    TextButton(onClick = { onDeleteProvider(p.id) }) {
                        Text("Remove")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add Provider Profile", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("HTTPS Base URL") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (Stored in Keystore)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Default Model") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isAnthropic) "Protocol: Anthropic-Compatible" else "Protocol: OpenAI-Compatible")
                    Switch(checked = isAnthropic, onCheckedChange = { isAnthropic = it })
                }
                if (validationError != null) {
                    Text(validationError.orEmpty())
                }
                Button(
                    onClick = {
                        if (name.isBlank() || !baseUrl.startsWith("https://") || apiKey.isBlank()) {
                            validationError = "Provide a name, valid https:// URL, and non-empty API key."
                        } else {
                            validationError = null
                            onSaveProvider(
                                ProviderProfile(
                                    id = UUID.randomUUID().toString(),
                                    name = name.trim(),
                                    protocol = if (isAnthropic) ProviderProtocol.ANTHROPIC_COMPATIBLE else ProviderProtocol.OPENAI_COMPATIBLE,
                                    baseUrl = baseUrl.trim(),
                                    apiKey = apiKey,
                                    defaultModel = model.trim(),
                                    isActive = true,
                                )
                            )
                            name = ""; baseUrl = ""; apiKey = ""; model = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save & Activate Provider")
                }
            }
        }
    }
}
