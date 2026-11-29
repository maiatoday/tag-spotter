package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.models.Model
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.runners.Runner
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.GenerateContentConfig
import com.google.adk.kt.types.Part

object TagAlongAgentFactory {
    const val AGENT_NAME = "TagAlongAgent"
    const val DEFAULT_MODEL_NAME = "gemini-4-hydrogen"

    fun createAgent(
        model: Model,
        tools: List<BaseTool> = emptyList(),
        catalogSchemaJson: String? = null,
        enableRichUi: Boolean = true,
        systemInstruction: String = TagAlongPrompts.buildSystemInstruction(
            catalogSchemaJson = if (enableRichUi) catalogSchemaJson else null,
            enableRichUi = enableRichUi
        )
    ): LlmAgent {
        return LlmAgent(
            name = AGENT_NAME,
            model = model,
            description = "Urban street art and walking tour companion",
            staticInstruction = Content(parts = listOf(Part(text = systemInstruction))),
            tools = tools,
            generateContentConfig = GenerateContentConfig(
                temperature = 0.7f
            )
        )
    }

    fun createRunner(agent: LlmAgent): Runner {
        return InMemoryRunner(agent = agent, appName = "TagAlongRunner")
    }

    fun createRunner(
        model: Model,
        streetArtTools: StreetArtTools,
        catalogSchemaJson: String? = null,
        enableRichUi: Boolean = true,
        systemInstruction: String = TagAlongPrompts.buildSystemInstruction(
            catalogSchemaJson = if (enableRichUi) catalogSchemaJson else null,
            enableRichUi = enableRichUi
        )
    ): Runner {
        val agent = createAgent(
            model = model,
            tools = streetArtTools.toTools(),
            catalogSchemaJson = catalogSchemaJson,
            enableRichUi = enableRichUi,
            systemInstruction = systemInstruction
        )
        return createRunner(agent)
    }
}
