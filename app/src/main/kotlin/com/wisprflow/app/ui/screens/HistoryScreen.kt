package com.wisprflow.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.core.AppGraph
import com.wisprflow.core.data.Dictation
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(graph: AppGraph) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val items by remember(query) { graph.history.observe(query) }.collectAsStateWithLifecycle(initialValue = emptyList())

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("Search dictations") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        if (items.isEmpty()) {
            Text(
                if (query.isBlank()) "Your dictations will show up here." else "No matches.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 24.dp),
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { d ->
                HistoryItem(
                    d,
                    onCopy = { text ->
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictation", text))
                        Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                    },
                    onShare = {
                        ctx.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d.cleanedText),
                                null,
                            )
                        )
                    },
                    onDelete = { scope.launch { graph.history.delete(d.id) } },
                )
            }
        }
    }
}

@Composable
private fun HistoryItem(d: Dictation, onCopy: (String) -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    var showRaw by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(if (showRaw) d.rawText else d.cleanedText, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${DateUtils.getRelativeTimeSpanString(d.createdAt)} · ${d.mode.lowercase()} · ${d.sttEngine} " +
                    "(${d.sttMs} ms) · ${d.cleanupEngine} (${d.cleanupMs} ms)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d.rawText != d.cleanedText) {
                    TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "Show cleaned" else "Show raw") }
                }
                Row(Modifier.weight(1f)) {}
                IconButton(onClick = { onCopy(if (showRaw) d.rawText else d.cleanedText) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy")
                }
                IconButton(onClick = onShare) { Icon(Icons.Filled.Share, contentDescription = "Share") }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
            }
        }
    }
}
