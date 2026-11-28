package com.t3code.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("CLI Coding Agents", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
            for (entry in catalog) {
                val rec = installed[entry.id]
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.Card,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.displayName, fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
                        Text(
                            text = if (rec != null) "Installed: ${rec.version}" else "Not installed • target ${entry.pinnedVersion}",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (rec != null) T3Colors.SuccessText else T3Colors.ForegroundMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onInstallAgent(entry) },
                                shape = buttonShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = T3Colors.ProminentAction,
                                    contentColor = T3Colors.ProminentActionForeground,
                                ),
                            ) {
                                Text(if (rec == null) "Install" else "Update", fontSize = 13.sp)
                            }
                            if (rec != null) {
                                OutlinedButton(
                                    onClick = { onLoginAgent(entry) },
                                    shape = buttonShape,
                                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                                ) {
                                    Text("Sign In", fontSize = 13.sp, color = T3Colors.Foreground)
                                }
                                TextButton(onClick = { onRollbackAgent(entry.id) }) {
                                    Text("Rollback", fontSize = 13.sp, color = T3Colors.ForegroundMuted)
                                }
                            }
                        }
                    }
                }
            }

            Text("Custom Providers (Android Keystore)", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
            for (p in providers) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    color = T3Colors.Card,
                    border = BorderStroke(1.dp, T3Colors.BorderCard),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${p.name} (${p.protocol.name})", fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
                            Text("${p.baseUrl} • model=${p.defaultModel}", fontSize = 12.sp, color = T3Colors.ForegroundMuted)
                            if (p.isActive) {
                                Text("ACTIVE via ProviderProxy", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = T3Colors.SuccessText)
                            }
                        }
                        TextButton(onClick = { onDeleteProvider(p.id) }) {
                            Text("Remove", color = T3Colors.DangerText)
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                color = T3Colors.Card,
                border = BorderStroke(1.dp, T3Colors.BorderCard),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add Provider Profile", fontWeight = FontWeight.SemiBold, color = T3Colors.Foreground)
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
                        Text(
                            text = if (isAnthropic) "Protocol: Anthropic-Compatible" else "Protocol: OpenAI-Compatible",
                            color = T3Colors.ForegroundMuted,
                            fontSize = 13.sp,
                        )
                        Switch(checked = isAnthropic, onCheckedChange = { isAnthropic = it })
                    }
                    if (validationError != null) {
                        Text(validationError.orEmpty(), color = T3Colors.DangerText, fontSize = 12.sp)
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
                        shape = buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = T3Colors.ProminentAction,
                            contentColor = T3Colors.ProminentActionForeground,
                        ),
                    ) {
                        Text("Save & Activate Provider", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
