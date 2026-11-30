package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.models.LlmRequest
import com.google.adk.kt.models.Model
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.GenerateContentConfig
import com.google.adk.kt.types.Part

/**
 * Generates a short, human-readable title for a TagAlong chat session
 * based on the user's first typed message.
 */
fun interface ChatTitleGenerator {
    suspend fun generateTitle(firstUserMessage: String): String?
}

object ChatTitleFormatter {
    const val DEFAULT_CHAT_TITLE = "Street Art Exploration"
    const val MAX_TITLE_LENGTH = 48
    private const val FALLBACK_MAX_LENGTH = 42

    private val labelPrefixRegex = Regex(
        pattern = """^(?:chat\s+title|title|name)\s*[:\-]\s*""",
        option = RegexOption.IGNORE_CASE
    )
    private val markdownListPrefixRegex = Regex("""^(?:#+\s*|[-*•]\s*|\d+[.)]\s*)""")
    private val whitespaceRegex = Regex("""\s+""")

    private val conversationalPrefixes = listOf(
        Regex("""^(?:hey|hi|hello)\s+tagalong[,!:\s]+""", RegexOption.IGNORE_CASE),
        Regex("""^tagalong[,!:\s]+""", RegexOption.IGNORE_CASE),
        Regex("""^(?:hey|hi|hello)[,!\s]+""", RegexOption.IGNORE_CASE),
        Regex("""^(?:can|could|would)\s+you\s+please\s+""", RegexOption.IGNORE_CASE),
        Regex("""^(?:can|could|would)\s+you\s+""", RegexOption.IGNORE_CASE),
        Regex("""^please\s+""", RegexOption.IGNORE_CASE),
        Regex("""^(?:i\s+would\s+like\s+to|i'd\s+like\s+to|i\s+want\s+to)\s+""", RegexOption.IGNORE_CASE),
        Regex("""^(?:tell\s+me\s+about|show\s+me|find\s+me|help\s+me)\s+""", RegexOption.IGNORE_CASE)
    )

    fun sanitizeTitle(raw: String, maxLength: Int = MAX_TITLE_LENGTH): String? {
        val firstLine = raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null

        var cleaned = firstLine
            .replace(markdownListPrefixRegex, "")
            .replace(labelPrefixRegex, "")
            .trim()

        // Strip matching or stray surrounding quotes/markdown emphasis
        val wrappers = setOf('"', '\'', '`', '*', '“', '”', '‘', '’')
        while (cleaned.length >= 2 && cleaned.first() in wrappers && cleaned.last() in wrappers) {
            cleaned = cleaned.substring(1, cleaned.length - 1).trim()
        }
        cleaned = cleaned
            .trimStart { it in wrappers }
            .trimEnd { it in wrappers }
            .replace(whitespaceRegex, " ")
            .trimEnd('.', ',', ':', ';', '-', '–', '—')
            .trim()

        if (cleaned.isBlank()) return null

        return truncateCleanly(cleaned, maxLength)
    }

    fun fallbackTitle(userMessage: String): String {
        var cleaned = userMessage
            .replace(whitespaceRegex, " ")
            .trim()

        if (cleaned.isBlank()) return DEFAULT_CHAT_TITLE

        // Iteratively strip conversational filler prefixes if a meaningful core remains
        var changed = true
        while (changed) {
            changed = false
            for (prefix in conversationalPrefixes) {
                val stripped = cleaned.replaceFirst(prefix, "").trim()
                if (stripped != cleaned && stripped.length >= 3) {
                    cleaned = stripped
                    changed = true
                    break
                }
            }
        }

        cleaned = cleaned
            .trimEnd('.', ',', ':', ';', '!', '?')
            .trim()

        if (cleaned.isBlank()) return DEFAULT_CHAT_TITLE

        val capitalized = cleaned.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase() else ch.toString()
        }

        return truncateCleanly(capitalized, FALLBACK_MAX_LENGTH)
    }

    private fun truncateCleanly(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        val limit = (maxLength - 1).coerceAtLeast(1)
        val slice = text.substring(0, limit)
        val lastSpace = slice.lastIndexOf(' ')
        val cut = if (lastSpace >= limit / 2) slice.substring(0, lastSpace) else slice
        return cut.trimEnd('.', ',', ':', ';', '-', ' ') + "…"
    }
}

class LlmChatTitleGenerator(
    private val modelProvider: () -> Model?
) : ChatTitleGenerator {

    override suspend fun generateTitle(firstUserMessage: String): String? {
        val trimmed = firstUserMessage.trim()
        if (trimmed.isBlank()) return null

        val model = runCatching { modelProvider() }.getOrNull() ?: return null

        return runCatching {
            val request = LlmRequest(
                model = model,
                contents = listOf(
                    Content(
                        role = "user",
                        parts = listOf(Part(text = "User's first message:\n$trimmed"))
                    )
                ),
                config = GenerateContentConfig(
                    systemInstruction = Content(
                        parts = listOf(Part(text = TITLE_SYSTEM_INSTRUCTION))
                    ),
                    temperature = 0.2f,
                    maxOutputTokens = 32
                )
            )

            var accumulated = ""
            model.generateContent(request, stream = false).collect { response ->
                val text = response.content?.parts?.mapNotNull { it.text }?.joinToString("") ?: ""
                if (text.isNotBlank()) {
                    accumulated = if (response.partial) accumulated + text else text
                }
            }

            ChatTitleFormatter.sanitizeTitle(accumulated)
        }.getOrNull()
    }

    companion object {
        const val TITLE_SYSTEM_INSTRUCTION =
            "You create short, descriptive chat titles for TagAlong, a street art and walking tour companion app. " +
                "Given the user's first typed message, return a concise 2 to 5 word title summarizing the topic, " +
                "location, or artist. Return ONLY the plain text title with no quotes, markdown, labels, or trailing punctuation."
    }
}
