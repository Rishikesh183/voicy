package com.wisprflow.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.core.AppGraph
import com.wisprflow.core.data.Replacement
import com.wisprflow.core.data.Settings
import kotlinx.coroutines.launch

@Composable
fun VocabularyScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val s by graph.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Words the recogniser gets wrong — names, brands, jargon. Matches whole words, ignoring case.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(from, { from = it }, label = { Text("Heard") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(to, { to = it }, label = { Text("Replace with") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Button(
            enabled = from.isNotBlank() && to.isNotBlank(),
            onClick = {
                val r = Replacement(from.trim(), to.trim())
                scope.launch { graph.settings.update { it.copy(replacements = it.replacements.filter { x -> !x.from.equals(r.from, true) } + r) } }
                from = ""; to = ""
            },
        ) { Text("Add") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(s.replacements) { i, r ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.from}  →  ${r.to}", Modifier.weight(1f))
                        IconButton(onClick = {
                            scope.launch { graph.settings.update { it.copy(replacements = it.replacements.filterIndexed { j, _ -> j != i }) } }
                        }) { Icon(Icons.Filled.Delete, contentDescription = "Remove ${r.from}") }
                    }
                }
            }
        }
    }
}
