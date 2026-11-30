package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.models.LlmRequest
import com.google.adk.kt.models.LlmResponse
import com.google.adk.kt.models.Model
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.Part
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTitleGeneratorTest {

    private class FakeTitleModel(
        private val responseText: String,
        private val shouldThrow: Boolean = false
    ) : Model {
        override val name: String = "fake-title-model"
        var lastRequest: LlmRequest? = null

        override fun generateContent(request: LlmRequest, stream: Boolean): Flow<LlmResponse> {
            lastRequest = request
            if (shouldThrow) {
                return flow { throw IllegalStateException("Network unavailable") }
            }
            return flowOf(
                LlmResponse(
                    content = Content(
                        role = "model",
                        parts = listOf(Part(text = responseText))
                    )
                )
            )
        }
    }

    @Test
    fun sanitizeTitleCleansQuotesMarkdownLabelsAndTrailingPunctuation() {
        assertEquals(
            "Kreuzberg Mural Walk",
            ChatTitleFormatter.sanitizeTitle("Title: \"**Kreuzberg Mural Walk.**\"\nExtra line ignored")
        )
        assertEquals(
            "Banksy Stencils in Bristol",
            ChatTitleFormatter.sanitizeTitle("## Banksy Stencils in Bristol:")
        )
        assertNull(ChatTitleFormatter.sanitizeTitle("   \n   "))
    }

    @Test
    fun sanitizeTitleTruncatesLongTitlesAtWordBoundary() {
        val longTitle = "Exploring Hidden Street Art Murals Around East Side Gallery in Berlin"
        val result = ChatTitleFormatter.sanitizeTitle(longTitle, maxLength = 30)
        assertNotNull(result)
        assertTrue(result.length <= 30, "Expected <= 30 chars, got ${result.length}: '$result'")
        assertTrue(result.endsWith("…"))
    }

    @Test
    fun fallbackTitleStripsConversationalFillerAndCapitalizes() {
        assertEquals(
            "Murals in Kreuzberg",
            ChatTitleFormatter.fallbackTitle("Hey TagAlong, can you show me murals in Kreuzberg?")
        )
        assertEquals(
            "Plan a Berlin walking tour",
            ChatTitleFormatter.fallbackTitle("please help me plan a Berlin walking tour!")
        )
        assertEquals(
            ChatTitleFormatter.DEFAULT_CHAT_TITLE,
            ChatTitleFormatter.fallbackTitle("   ")
        )
    }

    @Test
    fun llmChatTitleGeneratorReturnsSanitizedModelTitle() = runTest {
        val fakeModel = FakeTitleModel("\"Kreuzberg Street Art Tour.\"")
        val generator = LlmChatTitleGenerator { fakeModel }

        val title = generator.generateTitle("Can you plan a walking tour of murals in Kreuzberg?")

        assertEquals("Kreuzberg Street Art Tour", title)
        val request = assertNotNull(fakeModel.lastRequest)
        val promptText = request.contents.flatMap { it.parts }.mapNotNull { it.text }.joinToString("")
        assertTrue(promptText.contains("Kreuzberg"))
        val sysText = request.config.systemInstruction?.parts?.mapNotNull { it.text }?.joinToString("") ?: ""
        assertTrue(sysText.contains("2 to 5 word title"))
    }

    @Test
    fun llmChatTitleGeneratorReturnsNullWhenOfflineOrFailing() = runTest {
        val nullModelGenerator = LlmChatTitleGenerator { null }
        assertNull(nullModelGenerator.generateTitle("Find murals near me"))

        val failingGenerator = LlmChatTitleGenerator { FakeTitleModel("", shouldThrow = true) }
        assertNull(failingGenerator.generateTitle("Find murals near me"))

        val validGenerator = LlmChatTitleGenerator { FakeTitleModel("Should Not Run") }
        assertNull(validGenerator.generateTitle("   "))
    }
}
