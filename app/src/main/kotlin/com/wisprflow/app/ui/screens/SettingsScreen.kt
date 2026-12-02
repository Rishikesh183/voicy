package com.wisprflow.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.app.ui.ChoiceRow
import com.wisprflow.app.ui.LANGUAGES
import com.wisprflow.app.ui.Routes
import com.wisprflow.app.ui.SectionCard
import com.wisprflow.app.ui.SwitchRow
import com.wisprflow.core.AppGraph
import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.data.ByokProvider
import com.wisprflow.core.data.RoutingPolicy
import com.wisprflow.core.data.SecretStore
import com.wisprflow.core.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(graph: AppGraph, onNavigate: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val loaded by graph.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val s = loaded ?: return
    fun update(f: (Settings) -> Settings) { scope.launch { graph.settings.update(f) } }

    var cloudUrl by remember(s.cloudBaseUrl) { mutableStateOf(s.cloudBaseUrl) }
    var cloudToken by remember { mutableStateOf("") }
    var hasCloudToken by remember { mutableStateOf(false) }
    var byokKey by remember { mutableStateOf("") }
    var hasByokKey by remember { mutableStateOf(false) }
    var byokModel by remember(s.byokModel) { mutableStateOf(s.byokModel) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            hasCloudToken = graph.secrets.has(SecretStore.Key.CLOUD_TOKEN)
            hasByokKey = graph.secrets.has(SecretStore.Key.BYOK_KEY)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("Dictation") {
            ChoiceRow(
                "Language", LANGUAGES, s.language, { v -> update { it.copy(language = v) } },
                subtitle = if (s.language == "en") "Runs on the phone" else "Needs a multilingual model or the cloud",
            )
            ChoiceRow(
                "Auto-stop after silence",
                listOf(0 to "Off", 1000 to "1 s", 1500 to "1.5 s", 2000 to "2 s", 3000 to "3 s"),
                s.autoStopSilenceMs,
                { v -> update { it.copy(autoStopSilenceMs = v) } },
            )
            SwitchRow("Spoken commands", s.spokenCommands, "Say \"new line\" or \"new paragraph\"") { v ->
                update { it.copy(spokenCommands = v) }
            }
            SwitchRow("Haptic feedback", s.haptics) { v -> update { it.copy(haptics = v) } }
        }

        SectionCard("Cleanup") {
            ChoiceRow("Default mode", CleanupMode.entries.map { it to it.label }, s.cleanupMode, { v -> update { it.copy(cleanupMode = v) } })
            if (s.cleanupMode == CleanupMode.TRANSLATE) {
                ChoiceRow(
                    "Translate to",
                    LANGUAGES.filter { it.first != "auto" }.map { it.second to it.second },
                    s.translateTarget,
                    { v -> update { it.copy(translateTarget = v) } },
                )
            }
            Text(
                "Filler words and punctuation are always fixed on the phone. Formal, Email, Bullets and Translate use an AI model: on-device (Models screen), the cloud, or your own API key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { onNavigate(Routes.VOCABULARY) }) { Text("Custom vocabulary…") }
        }

        SectionCard("Cloud (Modal)") {
            SwitchRow(
                "Use cloud backend", s.cloudEnabled,
                "Sends audio to your Modal server for languages the phone can't handle",
            ) { v -> update { it.copy(cloudEnabled = v) } }
            if (s.cloudEnabled) {
                ChoiceRow(
                    "When to use it",
                    listOf(
                        RoutingPolicy.LOCAL_FIRST to "Phone first",
                        RoutingPolicy.CLOUD_FIRST to "Cloud first",
                        RoutingPolicy.LOCAL_ONLY to "Never (phone only)",
                    ),
                    s.routingPolicy,
                    { v -> update { it.copy(routingPolicy = v) } },
                )
                OutlinedTextField(
                    value = cloudUrl,
                    onValueChange = { cloudUrl = it },
                    label = { Text("Server URL (https://…modal.run)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cloudToken,
                    onValueChange = { cloudToken = it },
                    label = { Text(if (hasCloudToken) "Access token (saved — type to replace)" else "Access token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            update { it.copy(cloudBaseUrl = cloudUrl) }
                            if (cloudToken.isNotBlank()) {
                                withContext(Dispatchers.IO) { graph.secrets.set(SecretStore.Key.CLOUD_TOKEN, cloudToken) }
                                hasCloudToken = true
                                cloudToken = ""
                            }
                            testResult = "Saved"
                        }
                    }) { Text("Save") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            testResult = "Testing… (a cold start can take ~30 s)"
                            testResult = runCatching {
                                val token = cloudToken.ifBlank {
                                    withContext(Dispatchers.IO) { graph.secrets.get(SecretStore.Key.CLOUD_TOKEN) }.orEmpty()
                                }
                                "OK: " + graph.cloud.health(cloudUrl, token).take(80)
                            }.getOrElse { "Failed: ${it.message}" }
                        }
                    }) { Text("Test") }
                }
                testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                SwitchRow("Cloud AI cleanup", s.cloudCleanupEnabled, "Use the server's LLM for cleanup modes") { v ->
                    update { it.copy(cloudCleanupEnabled = v) }
                }
            }
        }

        SectionCard("Your own API key") {
            ChoiceRow(
                "Provider",
                ByokProvider.entries.map { it to it.label },
                s.byokProvider,
                { v -> update { it.copy(byokProvider = v, byokModel = "") } },
                subtitle = "Used for AI cleanup only; audio is never sent here",
            )
            if (s.byokProvider != ByokProvider.NONE) {
                OutlinedTextField(
                    value = byokModel,
                    onValueChange = { byokModel = it },
                    label = { Text("Model (default ${s.byokProvider.defaultModel})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = byokKey,
                    onValueChange = { byokKey = it },
                    label = { Text(if (hasByokKey) "API key (saved — type to replace)" else "API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            update { it.copy(byokModel = byokModel.trim()) }
                            if (byokKey.isNotBlank()) {
                                withContext(Dispatchers.IO) { graph.secrets.set(SecretStore.Key.BYOK_KEY, byokKey) }
                                hasByokKey = true
                                byokKey = ""
                            }
                        }
                    }) { Text("Save") }
                    if (hasByokKey) {
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { graph.secrets.set(SecretStore.Key.BYOK_KEY, null) }
                                hasByokKey = false
                            }
                        }) { Text("Remove key") }
                    }
                }
                Text(
                    "Keys are encrypted with the Android Keystore and never leave the phone except to the provider you chose.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard("History") {
            SwitchRow("Save dictations", s.saveHistory, "Stored only on this phone") { v -> update { it.copy(saveHistory = v) } }
            ChoiceRow(
                "Auto-delete",
                listOf(1 to "After 1 day", 7 to "After 7 days", 30 to "After 30 days", 90 to "After 90 days", 0 to "Never"),
                s.historyRetentionDays,
                { v -> update { it.copy(historyRetentionDays = v) }; scope.launch { graph.history.prune(v) } },
            )
            TextButton(onClick = { confirmClear = true }) { Text("Delete all history") }
        }

        SectionCard("Privacy") {
            Text(
                "• Audio is processed on the phone and never stored.\n" +
                    "• Cloud speech-to-text is off unless you turn it on; then audio goes only to the server URL above.\n" +
                    "• The keyboard only inserts your dictation; it doesn't read or log other typing.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all history?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { scope.launch { graph.history.deleteAll() }; confirmClear = false }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
