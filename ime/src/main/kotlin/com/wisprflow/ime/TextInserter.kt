package com.wisprflow.ime

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** What we committed, so "Undo" / "Undo cleanup" can find and replace it. */
data class Insertion(val committed: String, val raw: String, val cleaned: String)

object TextInserter {

    /**
     * Commits [text] at the cursor with smart spacing and casing. Returns the exact
     * string committed, or null if the editor rejected it (caller falls back to clipboard).
     */
    fun insert(ic: InputConnection?, editor: EditorInfo?, text: String): String? {
        if (ic == null || text.isEmpty()) return null
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        val prepared = prepare(before, text, isMultiLine(editor))
        ic.beginBatchEdit()
        val ok = ic.commitText(prepared, 1)
        ic.endBatchEdit()
        return if (ok) prepared else null
    }

    /** Spacing + casing rules, separated for unit tests. */
    fun prepare(before: String, text: String, multiLine: Boolean): String {
        var t = if (multiLine) text else text.replace(Regex("\\s*\\n+\\s*"), " ")
        t = adaptCase(before, t)
        val needsSpace = before.isNotEmpty() && !before.last().isWhitespace() &&
            before.last() !in "([{\"'/" && t.firstOrNull()?.let { it.isLetterOrDigit() || it == '-' } == true
        return if (needsSpace) " $t" else t
    }

    /** Mid-sentence insertion: "hello |" + "How are you" -> "how are you". */
    internal fun adaptCase(before: String, text: String): String {
        val prev = before.trimEnd()
        if (prev.isEmpty() || prev.last() in ".!?\n:") return text
        val firstWord = text.takeWhile { it.isLetter() || it == '\'' }
        if (firstWord.length < 2 || firstWord == "I" || firstWord.startsWith("I'")) return text
        // Leave acronyms / proper-looking words (second letter uppercase) alone.
        if (firstWord[0].isUpperCase() && firstWord[1].isLowerCase()) {
            return text[0].lowercaseChar() + text.substring(1)
        }
        return text
    }

    /**
     * Removes [ins] if it's still right before the cursor and commits [replacement].
     * Returns the newly committed text, or null if the editor content changed.
     */
    fun replaceLast(ic: InputConnection?, editor: EditorInfo?, ins: Insertion, replacement: String): String? {
        if (ic == null) return null
        val before = ic.getTextBeforeCursor(ins.committed.length + 64, 0)?.toString() ?: return null
        if (!before.endsWith(ins.committed)) return null
        ic.beginBatchEdit()
        ic.deleteSurroundingText(ins.committed.length, 0)
        val remaining = before.dropLast(ins.committed.length)
        val prepared = if (replacement.isEmpty()) "" else prepare(remaining, replacement, isMultiLine(editor))
        if (prepared.isNotEmpty()) ic.commitText(prepared, 1)
        ic.endBatchEdit()
        return prepared
    }

    fun backspace(ic: InputConnection?) {
        ic ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        }
    }

    /** Deletes the previous word (long-press backspace acceleration). */
    fun deleteWord(ic: InputConnection?) {
        ic ?: return
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        val trimmed = before.trimEnd()
        val wordStart = trimmed.lastIndexOfAny(charArrayOf(' ', '\n', '\t')) + 1
        ic.deleteSurroundingText(before.length - wordStart, 0)
    }

    /** Return key: performs the editor's action (Send, Search, Go…) or inserts a newline. */
    fun enter(ic: InputConnection?, editor: EditorInfo?) {
        ic ?: return
        val action = (editor?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (editor?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    fun isMultiLine(editor: EditorInfo?): Boolean {
        val type = editor?.inputType ?: return true
        return type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 ||
            type and InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE != 0
    }
}
