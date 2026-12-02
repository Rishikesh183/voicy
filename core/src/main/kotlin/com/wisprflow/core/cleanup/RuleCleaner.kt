package com.wisprflow.core.cleanup

import com.wisprflow.core.data.Replacement

/**
 * Tier-0 cleanup that needs no model: filler words, stutters, spacing, casing and
 * spoken "new line" / "new paragraph" commands. Always on; also the guardrail fallback
 * when an LLM misbehaves.
 */
class RuleCleaner {

    fun clean(input: String, spokenCommands: Boolean = true): String {
        var t = input.replace(Regex("[ \\t\\u00A0]+"), " ").trim()
        if (t.isEmpty()) return t
        if (spokenCommands) t = applySpokenCommands(t)
        t = removeFillers(t)
        t = collapseRepeats(t)
        t = fixPunctuation(t)
        t = fixCasing(t)
        return t.lines().joinToString("\n") { it.trim() }.trim()
    }

    /** Rule-only stand-in for [CleanupMode.BULLETS] when no LLM is available. */
    fun bullets(text: String): String =
        splitSentences(text).joinToString("\n") { "- " + it.trimEnd('.') }

    internal fun applySpokenCommands(t: String): String {
        // Keep a sentence-ending "." before the command; drop a comma and the command's own punctuation.
        var s = t.replace(Regex("(?i),?\\s*\\bnew paragraph\\b[,.;]?\\s*"), "\n\n")
        s = s.replace(Regex("(?i),?\\s*\\bnew line\\b[,.;]?\\s*"), "\n")
        return s
    }

    internal fun removeFillers(t: String): String {
        // "went, um, to" -> "went to": a comma-wrapped filler leaves no pause behind.
        var s = t.replace(Regex("(?i)(\\w),\\s*$FILLER_WORDS\\s*,\\s*"), "$1 ")
        s = s.replace(FILLERS, "$1")
        // Comma-delimited discourse fillers: "it was, you know, fine" -> "it was, fine"
        s = s.replace(Regex("(?i),\\s*(?:you know|i mean|like|sort of|kind of|basically)\\s*,"), ",")
        return s
    }

    internal fun collapseRepeats(t: String): String {
        var s = t.replace(Regex("(?i)\\b(\\w+(?:'\\w+)?)(?:[\\s,]+\\1\\b)+")) { m ->
            val w = m.groupValues[1]
            if (w.lowercase() in KEEP_DOUBLED) m.value else w
        }
        // Two-word false starts: "I think I think" -> "I think"
        s = s.replace(Regex("(?i)\\b(\\w+ \\w+)(?:[\\s,]+\\1\\b)+"), "$1")
        return s
    }

    internal fun fixPunctuation(t: String): String {
        var s = t
        s = s.replace(Regex("[ ]+([,.!?;:])"), "$1")            // no space before punctuation
        s = s.replace(Regex(",+"), ",")
        s = s.replace(Regex(",([.!?])"), "$1")                    // ",." -> "."
        s = s.replace(Regex("([.!?]),"), "$1")
        s = s.replace(Regex("(?m)^[ ]*[,.;:]+[ ]*"), "")          // leading punctuation on a line
        s = s.replace(Regex("([,;:!?])(?=[A-Za-z])"), "$1 ")       // space after punctuation
        s = s.replace(Regex("(?<=[a-z])\\.(?=[A-Za-z]{2,})"), ". ") // "end.Next" but not "e.g" or URLs w/ 1 char
        s = s.replace(Regex("[ ]{2,}"), " ")
        return s.trim().trimStart(',', ';', ':', ' ')
    }

    internal fun fixCasing(t: String): String {
        var s = t.replace(Regex("\\bi(?=('m|'ve|'ll|'d)?\\b)")) { "I" }
        val sb = StringBuilder(s)
        var capNext = true
        for (i in sb.indices) {
            val c = sb[i]
            if (capNext && c.isLetter()) {
                sb.setCharAt(i, c.uppercaseChar())
                capNext = false
            } else if (c == '.' || c == '!' || c == '?' || c == '\n') {
                // Only a sentence end when followed by whitespace/newline (skip "3.5", "e.g.")
                val next = sb.getOrNull(i + 1)
                capNext = c == '\n' || next == null || next == ' ' || next == '\n'
            } else if (!c.isWhitespace() && c != '"' && c != '\'' && c != '-') {
                capNext = false
            }
        }
        s = sb.toString()
        return s
    }

    private fun splitSentences(t: String): List<String> =
        t.split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val FILLER_WORDS = "(?:um+|uh+m*|er+m*|ah+|hmm+|mm+|mhm)"
        val FILLERS = Regex("(?i)(^|[\\s,.;!?])$FILLER_WORDS(?=[\\s,.;!?]|$)[,]?")
        val KEEP_DOUBLED = setOf("that", "had", "very", "no", "bye", "ha", "so", "really", "yeah", "is")
    }
}

/** Custom vocabulary: whole-word, case-insensitive replacements applied after transcription. */
object Vocabulary {
    fun apply(text: String, replacements: List<Replacement>): String =
        replacements.filter { it.from.isNotBlank() }.fold(text) { acc, r ->
            acc.replace(Regex("(?i)(?<![\\w])" + Regex.escape(r.from.trim()) + "(?![\\w])"), Regex.escapeReplacement(r.to))
        }
}
