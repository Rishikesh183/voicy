package com.wisprflow.core

import com.wisprflow.core.cleanup.CleanupMode
import com.wisprflow.core.cleanup.Guardrail
import com.wisprflow.core.cleanup.RuleCleaner
import com.wisprflow.core.cleanup.Vocabulary
import com.wisprflow.core.data.Replacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleCleanerTest {
    private val c = RuleCleaner()

    @Test fun removesFillers() {
        assertEquals("So I think we should go.", c.clean("um so I think uh we should go."))
        assertEquals("Hello there.", c.clean("Hello, um, there."))
        assertEquals("It was fine.", c.clean("It was, uhm, fine."))
    }

    @Test fun keepsWordsThatContainFillers() {
        assertEquals("The umbrella is under the hummingbird.", c.clean("the umbrella is under the hummingbird."))
    }

    @Test fun removesCommaDelimitedDiscourseFillers() {
        assertEquals("It was, fine.", c.clean("it was, you know, fine."))
    }

    @Test fun collapsesStutters() {
        assertEquals("I want the book.", c.clean("I I want the the book."))
        assertEquals("I think it works.", c.clean("I think I think it works."))
    }

    @Test fun keepsMeaningfulDoubles() {
        assertEquals("I know that that is true.", c.clean("I know that that is true."))
        assertEquals("No no no.", c.clean("no no no."))
    }

    @Test fun capitalizesSentencesAndI() {
        assertEquals("Hi. I'm here and I'd... I said yes.", c.clean("hi. i'm here and i'd... i said yes."))
        assertEquals("Version 3.5 is out.", c.clean("version 3.5 is out."))
    }

    @Test fun fixesSpacingAroundPunctuation() {
        assertEquals("Hello, world! How are you?", c.clean("hello ,world !how are you ?"))
    }

    @Test fun spokenCommands() {
        assertEquals("First line\nSecond line", c.clean("first line new line second line"))
        assertEquals("Para one.\n\nPara two.", c.clean("para one. New paragraph. para two."))
        assertEquals("first line new line second", c.clean("first line new line second", spokenCommands = false).lowercase())
    }

    @Test fun emptyInput() {
        assertEquals("", c.clean("   "))
        assertEquals("", c.clean("um uh"))
    }

    @Test fun bulletsFallback() {
        assertEquals("- Buy milk\n- Call mom", c.bullets("Buy milk. Call mom."))
    }

    @Test fun vocabularyIsWholeWordCaseInsensitive() {
        val r = listOf(Replacement("wisper flow", "Wisprflow"), Replacement("gpt", "GPT"))
        assertEquals("I use Wisprflow with GPT, not gpts.", Vocabulary.apply("I use wisper flow with gpt, not gpts.", r))
        assertEquals("cost \$5", Vocabulary.apply("cost five", listOf(Replacement("five", "\$5"))))
    }
}

class GuardrailTest {
    @Test fun stripsThinkTagsAndPreambles() {
        assertEquals("Hello there.", Guardrail.sanitize("<think>\n\n</think>\n\nHello there."))
        assertEquals("Hello there.", Guardrail.sanitize("Here is the cleaned text: Hello there."))
        assertEquals("Hello there.", Guardrail.sanitize("\"Hello there.\""))
    }

    @Test fun lengthBudget() {
        val input = "We should meet tomorrow at noon to discuss the plan."
        assertTrue(Guardrail.accept(input, "We should meet tomorrow at noon to discuss the plan.", CleanupMode.CLEAN))
        assertFalse(Guardrail.accept(input, input.repeat(3), CleanupMode.CLEAN))
        assertTrue(Guardrail.accept(input, "Hi,\n\n$input\n\nThanks", CleanupMode.EMAIL))
        assertFalse(Guardrail.accept(input, "   ", CleanupMode.CLEAN))
    }
}
