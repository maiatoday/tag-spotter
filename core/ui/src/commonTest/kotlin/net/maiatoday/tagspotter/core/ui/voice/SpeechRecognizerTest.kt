package net.maiatoday.tagspotter.core.ui.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechRecognizerTest {

    @Test
    fun appendSpokenText_whenCurrentIsEmpty_returnsTrimmedSpokenText() {
        assertEquals("Find street art nearby", appendSpokenText("", "  Find street art nearby  "))
    }

    @Test
    fun appendSpokenText_whenCurrentIsBlank_replacesWithSpokenText() {
        assertEquals("Banksy mural", appendSpokenText("   ", "Banksy mural"))
    }

    @Test
    fun appendSpokenText_whenCurrentHasText_appendsWithSingleSpace() {
        assertEquals("Show me murals in Berlin", appendSpokenText("Show me", "murals in Berlin"))
    }

    @Test
    fun appendSpokenText_whenCurrentEndsWithSpace_doesNotDoubleSpace() {
        assertEquals("Show me murals", appendSpokenText("Show me ", "murals"))
    }

    @Test
    fun appendSpokenText_whenSpokenIsBlank_returnsCurrentUnchanged() {
        assertEquals("Existing text", appendSpokenText("Existing text", "   "))
    }
}
