package com.wisprflow.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.wisprflow.core.DictationResult
import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.graph
import com.wisprflow.core.stt.FixAction
import kotlinx.coroutines.launch

/**
 * The voice keyboard. Compose needs a LifecycleOwner + SavedStateRegistryOwner on the
 * view tree, which InputMethodService doesn't provide, so we implement both here.
 */
class DictationIME : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val graph by lazy { applicationContext.graph }

    /** Last thing we inserted, for "Undo" and "Undo cleanup". */
    private val lastInsertion = mutableStateOf<Insertion?>(null)
    private val editorInfo = mutableStateOf<EditorInfo?>(null)

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleScope.launch {
            graph.controller.results.collect { insertResult(it) }
        }
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@DictationIME))
            setViewTreeLifecycleOwner(this@DictationIME)
            setViewTreeSavedStateRegistryOwner(this@DictationIME)
            setContent {
                KeyboardScreen(
                    graph = graph,
                    editorInfo = editorInfo.value,
                    lastInsertion = lastInsertion.value,
                    actions = actions,
                )
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        editorInfo.value = info
        if (!restarting) lastInsertion.value = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        graph.controller.warmUp()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Never keep the mic open once the keyboard is gone.
        if (graph.controller.isActive) graph.controller.cancel()
        graph.controller.acknowledge()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        graph.controller.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private fun insertResult(r: DictationResult) {
        val committed = TextInserter.insert(currentInputConnection, currentInputEditorInfo, r.cleaned)
        if (committed != null) {
            lastInsertion.value = Insertion(committed, r.raw, r.cleaned)
        } else {
            copyToClipboard(r.cleaned)
            Toast.makeText(this, "This app blocked typing — text copied, long-press to paste", Toast.LENGTH_LONG).show()
        }
    }

    private fun copyToClipboard(text: String) {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Dictation", text))
    }

    private fun openApp(route: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_ROUTE, route)
        } ?: return
        startActivity(intent)
    }

    private val actions = object : KeyboardActions {
        override fun mic() = graph.controller.toggle()
        override fun micDown() = graph.controller.start()
        override fun micUp() = graph.controller.stop()
        override fun cancel() = graph.controller.cancel()
        override fun backspace() {
            if (graph.controller.isActive) return
            TextInserter.backspace(currentInputConnection)
        }
        override fun deleteWord() = TextInserter.deleteWord(currentInputConnection)
        override fun space() { currentInputConnection?.commitText(" ", 1) }
        override fun enter() = TextInserter.enter(currentInputConnection, currentInputEditorInfo)
        override fun switchKeyboard() {
            if (!switchToNextInputMethod(false)) showPicker()
        }
        override fun showPicker() {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
        override fun setMode(mode: CleanupMode) {
            graph.scope.launch { graph.settings.update { it.copy(cleanupMode = mode) } }
        }
        override fun undoCleanup() {
            val ins = lastInsertion.value ?: return
            TextInserter.replaceLast(currentInputConnection, currentInputEditorInfo, ins, ins.raw)?.let {
                lastInsertion.value = ins.copy(committed = it, cleaned = ins.raw)
            }
        }
        override fun undo() {
            val ins = lastInsertion.value ?: return
            TextInserter.replaceLast(currentInputConnection, currentInputEditorInfo, ins, "")
            lastInsertion.value = null
        }
        override fun insertText(text: String) {
            TextInserter.insert(currentInputConnection, currentInputEditorInfo, text)?.let {
                lastInsertion.value = Insertion(it, text, text)
            }
        }
        override fun fix(action: FixAction) = openApp(
            when (action) {
                FixAction.GRANT_MIC -> "permissions"
                FixAction.DOWNLOAD_MODEL -> "models"
                FixAction.OPEN_SETTINGS -> "settings"
            }
        )
        override fun openSettings() = openApp("settings")
    }

    companion object {
        const val EXTRA_ROUTE = "com.wisprflow.ROUTE"
    }
}

interface KeyboardActions {
    fun mic()
    fun micDown()
    fun micUp()
    fun cancel()
    fun backspace()
    fun deleteWord()
    fun space()
    fun enter()
    fun switchKeyboard()
    fun showPicker()
    fun setMode(mode: CleanupMode)
    fun undoCleanup()
    fun undo()
    fun insertText(text: String)
    fun fix(action: FixAction)
    fun openSettings()
}
