package com.wisprflow.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class TextInserterTest {
    @Test fun addsSpaceAfterWord() {
        assertEquals(" how are you", TextInserter.prepare("Hello", "How are you", multiLine = true))
    }

    @Test fun keepsCapitalAfterSentenceEnd() {
        assertEquals(" How are you", TextInserter.prepare("Hello.", "How are you", multiLine = true))
        assertEquals("How are you", TextInserter.prepare("Hello. ", "How are you", multiLine = true))
        assertEquals("How are you", TextInserter.prepare("", "How are you", multiLine = true))
    }

    @Test fun keepsIAndAcronyms() {
        assertEquals(" I think so", TextInserter.prepare("well", "I think so", multiLine = true))
        assertEquals(" NASA called", TextInserter.prepare("so", "NASA called", multiLine = true))
    }

    @Test fun noSpaceAfterOpeningBracket() {
        assertEquals("note", TextInserter.prepare("(", "Note", multiLine = true))
    }

    @Test fun flattensNewlinesInSingleLineFields() {
        assertEquals("- a - b", TextInserter.prepare("", "- a\n- b", multiLine = false))
        assertEquals("- a\n- b", TextInserter.prepare("", "- a\n- b", multiLine = true))
    }
}
