package com.wisprflow.app.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.app.ui.DeviceStatus
import com.wisprflow.app.ui.formatBytes
import com.wisprflow.app.ui.resumeTick
import com.wisprflow.core.AppGraph
import com.wisprflow.core.models.ModelKind
import com.wisprflow.core.models.ModelState
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(graph: AppGraph, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = resumeTick()
    var permTick by remember { mutableIntStateOf(0) }

    val keyboardOn = remember(tick) { DeviceStatus.keyboardEnabled(ctx) }
    val micOn = remember(tick, permTick) { DeviceStatus.micGranted(ctx) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }

    // Pick the default model by RAM: Tiny on < 3 GB phones, Base otherwise.
    val sttModels = graph.models.catalog.ofKind(ModelKind.STT)
    val suggested = remember {
        val ram = graph.models.totalRamMb()
        if (ram < 3000) sttModels.first { it.id == "moonshine-tiny-en" } else sttModels.first { it.recommended }
    }
    val states by graph.models.states.collectAsStateWithLifecycle(initialValue = emptyMap())
    val modelState = states[suggested.id] ?: ModelState.NotInstalled
    val anyInstalled = states.any { (id, st) -> st == ModelState.Installed && graph.models.catalog.byId(id)?.kind == ModelKind.STT }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Speak in any app and get clean text. Speech is recognised on your phone — audio only leaves it if you turn on cloud.",
            style = MaterialTheme.typography.bodyLarge,
        )

        Step(1, "Enable the Wisprflow keyboard", done = keyboardOn) {
            Text("Turn on \"Wisprflow Voice\" in the keyboard list. Android will show a standard warning that keyboards can read what you type — Wisprflow only inserts your dictation.")
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) {
                Text(if (keyboardOn) "Open keyboard settings" else "Enable keyboard")
            }
        }

        Step(2, "Allow the microphone", done = micOn) {
            Text("Needed to hear you. Recording only happens while the mic button is active.")
            if (!micOn) Button(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow microphone") }
        }

        Step(3, "Download a speech model", done = anyInstalled) {
            Text("${suggested.name} · ${formatBytes(suggested.sizeBytes)}. ${suggested.description}")
            when (val st = modelState) {
                is ModelState.Downloading -> {
                    LinearProgressIndicator(progress = { st.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${formatBytes(st.bytes)} of ${formatBytes(st.total)}", style = MaterialTheme.typography.bodySmall)
                }
                ModelState.Queued -> Text("Waiting for network…")
                ModelState.Verifying -> Text("Verifying…")
                ModelState.Extracting -> Text("Unpacking…")
                ModelState.Installed -> Text("Ready.")
                is ModelState.Failed -> {
                    Text(st.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = { graph.models.download(suggested.id) }) { Text("Retry") }
                }
                ModelState.NotInstalled -> Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    graph.models.download(suggested.id)
                    scope.launch { graph.settings.update { it.copy(sttModelId = suggested.id) } }
                }) { Text("Download") }
            }
        }

        Spacer(Modifier.size(4.dp))
        Button(
            onClick = {
                scope.launch { graph.settings.update { it.copy(onboardingDone = true) } }
                onDone()
            },
            enabled = keyboardOn && micOn,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (anyInstalled) "Start dictating" else "Continue (model keeps downloading)") }
    }
}

@Composable
private fun Step(n: Int, title: String, done: Boolean, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                    contentDescription = if (done) "Done" else "Not done",
                    tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.width(8.dp))
                Text("$n. $title", style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}
