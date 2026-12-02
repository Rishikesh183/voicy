package com.wisprflow.app.ui.screens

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.app.ui.formatBytes
import com.wisprflow.core.AppGraph
import com.wisprflow.core.data.Settings
import com.wisprflow.core.models.BenchmarkResult
import com.wisprflow.core.models.ModelKind
import com.wisprflow.core.models.ModelSpec
import com.wisprflow.core.models.ModelState
import kotlinx.coroutines.launch

@Composable
fun ModelsScreen(graph: AppGraph) {
    val mm = graph.models
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
    val states by mm.states.collectAsStateWithLifecycle(initialValue = emptyMap())
    val bench = remember { mutableStateMapOf<String, Result<BenchmarkResult>>() }
    var benchRunning by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ModelSpec?>(null) }
    val ram = remember { mm.totalRamMb() }
    val free = remember(states) { mm.freeBytes() }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "This phone: ${"%.1f".format(ram / 1024f)} GB RAM · ${formatBytes(free)} free",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        item { Text("Speech to text", style = MaterialTheme.typography.titleMedium) }
        items(mm.catalog.ofKind(ModelKind.STT), key = { it.id }) { spec ->
            val st = states[spec.id] ?: ModelState.NotInstalled
            ModelCard(
                spec = spec,
                state = st,
                fits = mm.fitsDevice(spec),
                onDownload = { mm.download(spec.id) },
                onCancel = { mm.cancel(spec.id) },
                onDelete = { confirmDelete = spec },
            ) {
                if (st == ModelState.Installed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = settings.sttModelId == spec.id,
                            onClick = { scope.launch { graph.settings.update { it.copy(sttModelId = spec.id) } } },
                        )
                        Text("Use this model", Modifier.weight(1f))
                        TextButton(
                            enabled = benchRunning == null,
                            onClick = {
                                benchRunning = spec.id
                                scope.launch {
                                    bench[spec.id] = runCatching { graph.benchmark.run(spec) }
                                    benchRunning = null
                                }
                            },
                        ) { Text(if (benchRunning == spec.id) "Testing…" else "Speed test") }
                    }
                    bench[spec.id]?.let { BenchmarkView(it) }
                }
            }
        }
        item { Text("AI cleanup (on device)", style = MaterialTheme.typography.titleMedium) }
        items(mm.catalog.ofKind(ModelKind.LLM), key = { it.id }) { spec ->
            val st = states[spec.id] ?: ModelState.NotInstalled
            ModelCard(
                spec = spec,
                state = st,
                fits = mm.fitsDevice(spec),
                onDownload = { mm.download(spec.id) },
                onCancel = { mm.cancel(spec.id) },
                onDelete = { confirmDelete = spec },
            ) {
                if (st == ModelState.Installed) {
                    val on = settings.localLlmEnabled && settings.llmModelId == spec.id
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use for AI cleanup", Modifier.weight(1f))
                        Switch(
                            checked = on,
                            enabled = mm.fitsDevice(spec),
                            onCheckedChange = { v ->
                                scope.launch { graph.settings.update { it.copy(localLlmEnabled = v, llmModelId = spec.id) } }
                            },
                        )
                    }
                }
            }
        }
        item {
            Text(
                "Models download from GitHub (sherpa-onnx) and Hugging Face and are checked against a SHA-256 hash before use.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }

    confirmDelete?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${spec.name}?") },
            text = { Text("Frees ${formatBytes(mm.diskUsage(spec.id))}. You can download it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    mm.delete(spec.id)
                    if (spec.kind == ModelKind.LLM) scope.launch { graph.localLlm.release() }
                    if (spec.kind == ModelKind.STT) scope.launch { graph.recognizers.release() }
                    confirmDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ModelCard(
    spec: ModelSpec,
    state: ModelState,
    fits: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    extra: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(spec.name, style = MaterialTheme.typography.titleSmall)
            Text(spec.description, style = MaterialTheme.typography.bodySmall)
            Text(
                buildString {
                    append(formatBytes(spec.sizeBytes))
                    if (spec.kind == ModelKind.STT) append(if (spec.streaming) " · live preview" else " · text on stop")
                    if (spec.minRamMb > 0) append(" · needs ${spec.minRamMb / 1024} GB RAM")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!fits) {
                Text("This phone may be too small for this model.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            when (state) {
                ModelState.NotInstalled -> Button(onClick = onDownload) { Text("Download") }
                ModelState.Queued -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Waiting for network…", Modifier.weight(1f)); TextButton(onClick = onCancel) { Text("Cancel") }
                }
                is ModelState.Downloading -> {
                    LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${formatBytes(state.bytes)} / ${formatBytes(state.total)}", Modifier.weight(1f))
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                }
                ModelState.Verifying -> Text("Verifying checksum…")
                ModelState.Extracting -> Text("Unpacking…")
                is ModelState.Failed -> {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onDownload) { Text("Retry") }
                }
                ModelState.Installed -> {
                    extra()
                    OutlinedButton(onClick = onDelete) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun BenchmarkView(r: Result<BenchmarkResult>) {
    r.onSuccess { b ->
        Column {
            Text(
                "Load ${b.loadMs} ms · ${"%.1f".format(b.audioSec)} s audio in ${b.decodeMs} ms · RTF ${"%.2f".format(b.rtf)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "10 s clip ≈ ${b.projected10sMs} ms " + if (b.passesPhase0) "(meets < 1.5 s target)" else "(slower than the 1.5 s target)",
                style = MaterialTheme.typography.bodySmall,
                color = if (b.passesPhase0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text("Memory: PSS ${b.pssMb} MB · native heap ${b.nativeHeapMb} MB", style = MaterialTheme.typography.bodySmall)
            Text("\"${b.text}\"", style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
    }.onFailure { Text("Speed test failed: ${it.message}", color = MaterialTheme.colorScheme.error) }
}
