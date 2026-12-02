package com.wisprflow.ime

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisprflow.core.AppGraph
import com.wisprflow.core.DictationState
import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.data.Settings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun KeyboardScreen(
    graph: AppGraph,
    editorInfo: EditorInfo?,
    lastInsertion: Insertion?,
    actions: KeyboardActions,
) {
    val state by graph.controller.state.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = Settings())
    var showHistory by remember { mutableStateOf(false) }
    val view = LocalView.current
    val haptic: () -> Unit = {
        if (settings.haptics) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    // Buzz when recording starts/stops so the user knows without looking.
    val listening = state is DictationState.Listening
    LaunchedEffect(listening) { if (settings.haptics) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }

    KeyboardTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                PreviewStrip(state, lastInsertion, actions)
                Spacer(Modifier.height(4.dp))
                if (showHistory) {
                    HistoryPanel(graph, onPick = { actions.insertText(it); showHistory = false }, modifier = Modifier.height(184.dp))
                } else {
                    ModeRow(settings.cleanupMode) { haptic(); actions.setMode(it) }
                    Spacer(Modifier.height(6.dp))
                    MainRow(state, editorInfo, actions, haptic)
                }
                Spacer(Modifier.height(6.dp))
                BottomRow(
                    showHistory = showHistory,
                    onHistory = { haptic(); showHistory = !showHistory },
                    actions = actions,
                    haptic = haptic,
                )
            }
        }
    }
}

@Composable
private fun KeyboardTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun PreviewStrip(state: DictationState, last: Insertion?, actions: KeyboardActions) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (state) {
            is DictationState.Idle, is DictationState.Done -> {
                val note = (state as? DictationState.Done)?.result?.note
                Text(
                    text = note ?: if (state is DictationState.Done) "Inserted" else "Tap the mic and speak",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (last != null) {
                    if (last.raw != last.cleaned) {
                        TextButton(onClick = actions::undoCleanup) { Text("Undo cleanup") }
                    }
                    TextButton(onClick = actions::undo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo insertion", modifier = Modifier.size(18.dp))
                    }
                }
            }
            is DictationState.Preparing -> Busy(state.message)
            is DictationState.Listening -> {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                Spacer(Modifier.width(8.dp))
                Text(formatElapsed(state.elapsedMs), fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = state.partial.ifBlank { if (state.streaming) "Listening…" else "Listening… text appears when you stop" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions::cancel) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel dictation", modifier = Modifier.size(18.dp))
                }
            }
            is DictationState.Transcribing -> Busy(if (state.engine == "cloud") "Transcribing in the cloud…" else "Transcribing…")
            is DictationState.Cleaning -> Busy("Cleaning up: " + state.raw)
            is DictationState.Error -> {
                Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                state.action?.let { a -> TextButton(onClick = { actions.fix(a) }) { Text("Fix") } }
            }
        }
    }
}

@Composable
private fun Busy(message: String) {
    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
    Spacer(Modifier.width(10.dp))
    Text(message, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ModeRow(selected: CleanupMode, onSelect: (CleanupMode) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(CleanupMode.entries) { m ->
            FilterChip(selected = m == selected, onClick = { onSelect(m) }, label = { Text(m.label) })
        }
    }
}

@Composable
private fun MainRow(state: DictationState, editorInfo: EditorInfo?, actions: KeyboardActions, haptic: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(112.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        RepeatKey(
            icon = Icons.AutoMirrored.Filled.Backspace,
            description = "Backspace",
            onPress = { haptic(); actions.backspace() },
            onRepeat = { actions.backspace() },
            onLongRepeat = { actions.deleteWord() },
        )
        MicButton(state, actions, haptic)
        KeyButton(
            icon = Icons.AutoMirrored.Filled.KeyboardReturn,
            description = enterLabel(editorInfo),
            onClick = { haptic(); actions.enter() },
        )
    }
}

@Composable
private fun MicButton(state: DictationState, actions: KeyboardActions, haptic: () -> Unit) {
    val listening = state is DictationState.Listening
    val busy = state is DictationState.Preparing || state is DictationState.Transcribing || state is DictationState.Cleaning
    val level = (state as? DictationState.Listening)?.level ?: 0f
    val scale by animateFloatAsState(if (listening) 1f + level * 0.25f else 1f, tween(90), label = "level")
    val bg = if (listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val fg = if (listening) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(104.dp)) {
        if (listening) {
            Box(Modifier.size(96.dp).scale(scale).clip(CircleShape).background(bg.copy(alpha = 0.25f)))
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(if (busy) MaterialTheme.colorScheme.secondaryContainer else bg)
                .semantics { contentDescription = if (listening) "Stop dictation" else "Start dictation" }
                .pointerInput(listening, busy) {
                    detectTapGestures(
                        onPress = {
                            if (busy) return@detectTapGestures
                            haptic()
                            val wasListening = listening
                            val t0 = System.currentTimeMillis()
                            if (!wasListening) actions.micDown()
                            val released = tryAwaitRelease()
                            val held = System.currentTimeMillis() - t0
                            when {
                                wasListening -> actions.micUp()            // tap to stop
                                released && held >= HOLD_TO_TALK_MS -> actions.micUp() // push-to-talk
                                !released -> actions.micUp()
                            }
                        },
                    )
                },
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
            } else {
                Icon(
                    if (listening) Icons.Filled.Stop else Icons.Filled.Mic,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(38.dp),
                )
            }
        }
    }
}

@Composable
private fun BottomRow(showHistory: Boolean, onHistory: () -> Unit, actions: KeyboardActions, haptic: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallKey(Icons.Filled.Language, "Switch keyboard", onClick = { haptic(); actions.switchKeyboard() }, onLongClick = actions::showPicker)
        SmallKey(Icons.Filled.Settings, "Settings", onClick = { haptic(); actions.openSettings() })
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = 6.dp)
                .height(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable { haptic(); actions.space() }
                .semantics { contentDescription = "Space" },
        )
        SmallKey(
            Icons.Filled.History,
            if (showHistory) "Close history" else "Recent dictations",
            onClick = onHistory,
            highlighted = showHistory,
        )
    }
}

@Composable
private fun HistoryPanel(graph: AppGraph, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val items by remember { graph.history.observe(limit = 20) }.collectAsStateWithLifecycle(initialValue = emptyList())
    if (items.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("No dictations yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(items, key = { it.id }) { d ->
            AssistChip(
                onClick = { onPick(d.cleanedText) },
                label = { Text(d.cleanedText, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun KeyButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
    ) { Icon(icon, contentDescription = null) }
}

@Composable
private fun RepeatKey(
    icon: ImageVector,
    description: String,
    onPress: () -> Unit,
    onRepeat: () -> Unit,
    onLongRepeat: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    onPress()
                    val job: Job = scope.launch {
                        delay(400)
                        var n = 0
                        while (true) {
                            if (n < 15) onRepeat() else onLongRepeat()
                            n++
                            delay(if (n < 15) 60 else 150)
                        }
                    }
                    tryAwaitRelease()
                    job.cancel()
                })
            },
    ) { Icon(icon, contentDescription = null) }
}

@Composable
private fun SmallKey(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(46.dp, 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (highlighted) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHighest
            )
            .semantics { contentDescription = description }
            .pointerInput(onLongClick) {
                detectTapGestures(onTap = { onClick() }, onLongPress = onLongClick?.let { lc -> { lc() } })
            },
    ) { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) }
}

private fun enterLabel(info: EditorInfo?): String = when ((info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION) {
    EditorInfo.IME_ACTION_SEND -> "Send"
    EditorInfo.IME_ACTION_SEARCH -> "Search"
    EditorInfo.IME_ACTION_GO -> "Go"
    EditorInfo.IME_ACTION_NEXT -> "Next"
    EditorInfo.IME_ACTION_DONE -> "Done"
    else -> "Return"
}

private fun formatElapsed(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

private const val HOLD_TO_TALK_MS = 450L
