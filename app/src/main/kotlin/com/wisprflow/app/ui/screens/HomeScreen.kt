package com.wisprflow.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.app.ui.DeviceStatus
import com.wisprflow.app.ui.Routes
import com.wisprflow.app.ui.SectionCard
import com.wisprflow.app.ui.resumeTick
import com.wisprflow.core.AppGraph
import com.wisprflow.core.data.Settings
import com.wisprflow.core.models.ModelState
import com.wisprflow.core.stt.SttRouter

@Composable
fun HomeScreen(graph: AppGraph, onNavigate: (String) -> Unit) {
    val ctx = LocalContext.current
    val tick = resumeTick()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
    val states by graph.models.states.collectAsStateWithLifecycle(initialValue = emptyMap())
    val keyboardOn = remember(tick) { DeviceStatus.keyboardEnabled(ctx) }
    val keyboardSelected = remember(tick) { DeviceStatus.keyboardSelected(ctx) }
    val micOn = remember(tick) { DeviceStatus.micGranted(ctx) }
    val localModel = remember(settings, states) { graph.router.localSpec(settings) }
    var tryText by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("Status") {
            StatusLine("Keyboard enabled", keyboardOn, if (!keyboardOn) ({ onNavigate(Routes.ONBOARDING) }) else null)
            StatusLine("Microphone allowed", micOn, if (!micOn) ({ onNavigate(Routes.ONBOARDING) }) else null)
            val modelLabel = localModel?.let { "Speech model: ${it.name}" }
                ?: if (settings.cloudEnabled) "Using cloud speech-to-text" else "No speech model for ${SttRouter.languageName(settings.language)}"
            StatusLine(modelLabel, localModel != null || settings.cloudEnabled, { onNavigate(Routes.MODELS) })
            val downloading = states.values.any { it is ModelState.Downloading || it == ModelState.Queued || it == ModelState.Extracting }
            if (downloading) Text("A model is downloading…", style = MaterialTheme.typography.bodySmall)
        }

        SectionCard("Try it") {
            Text(
                if (keyboardSelected) "Tap the box and press the mic."
                else "Tap the box, then switch to the Wisprflow keyboard.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = tryText,
                onValueChange = { tryText = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                placeholder = { Text("Your dictation appears here") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { DeviceStatus.showKeyboardPicker(ctx) }) { Text("Switch keyboard") }
                if (tryText.isNotEmpty()) TextButton(onClick = { tryText = "" }) { Text("Clear") }
            }
        }

        SectionCard("Manage") {
            NavLine("Models", "Download speech and AI cleanup models, run the speed test") { onNavigate(Routes.MODELS) }
            NavLine("Settings", "Language, cleanup mode, cloud, your own API key") { onNavigate(Routes.SETTINGS) }
            NavLine("History", "Search, copy and delete past dictations") { onNavigate(Routes.HISTORY) }
            NavLine("Vocabulary", "Fix names and jargon automatically") { onNavigate(Routes.VOCABULARY) }
        }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean, onFix: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = if (ok) "OK" else "Needs attention",
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Text(label, Modifier.weight(1f).padding(start = 8.dp))
        if (!ok && onFix != null) TextButton(onClick = onFix) { Text("Fix") }
    }
}

@Composable
private fun NavLine(title: String, subtitle: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
