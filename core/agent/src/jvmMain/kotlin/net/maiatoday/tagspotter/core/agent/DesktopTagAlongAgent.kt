package net.maiatoday.tagspotter.core.agent

import com.google.adk.kt.models.Gemini
import com.google.adk.kt.runners.Runner
import com.google.adk.kt.tools.BaseTool
import com.google.genai.Client
import java.io.File
import java.net.URI
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.core.sync.HybridSpotRepository

actual fun StreetArtTools.toTools(): List<BaseTool> = generatedTools()

internal actual fun localFileExists(rawPath: String): Boolean {
    val cleanPath = when {
        rawPath.startsWith("file:") -> runCatching { File(URI(rawPath)).path }.getOrNull()
            ?: rawPath.removePrefix("file://").removePrefix("file:")
        else -> rawPath
    }
    if (cleanPath.isBlank()) return false
    val file = File(cleanPath)
    return file.exists() && file.isFile
}

fun createDesktopGeminiModel(
    apiKey: String,
    modelName: String = TagAlongAgentFactory.DEFAULT_MODEL_NAME
): Gemini {
    val client = Client.builder().apiKey(apiKey).build()
    return Gemini(client = client, name = modelName)
}

fun createDesktopChatTitleGenerator(
    apiKeyProvider: () -> String,
    modelName: String = TagAlongAgentFactory.DEFAULT_MODEL_NAME
): ChatTitleGenerator {
    val lock = Any()
    var cachedKey: String? = null
    var cachedModel: Gemini? = null
    return LlmChatTitleGenerator {
        val currentKey = apiKeyProvider().trim()
        if (currentKey.isBlank()) return@LlmChatTitleGenerator null
        synchronized(lock) {
            if (cachedKey != currentKey) {
                cachedKey = currentKey
                cachedModel = null
            }
            cachedModel ?: createDesktopGeminiModel(currentKey, modelName).also { cachedModel = it }
        }
    }
}

fun createDesktopTagAlongRunner(
    apiKey: String,
    hybridSpotRepository: HybridSpotRepository,
    locationProvider: LocationProvider? = null,
    catalogSchemaJson: String? = null,
    modelName: String = TagAlongAgentFactory.DEFAULT_MODEL_NAME,
    enableRichUi: Boolean = true,
    systemInstruction: String = TagAlongPrompts.buildSystemInstruction(
        catalogSchemaJson = if (enableRichUi) catalogSchemaJson else null,
        enableRichUi = enableRichUi
    )
): Runner {
    val model = createDesktopGeminiModel(apiKey, modelName)
    val tools = StreetArtTools(hybridSpotRepository, locationProvider)
    return TagAlongAgentFactory.createRunner(
        model = model,
        streetArtTools = tools,
        catalogSchemaJson = catalogSchemaJson,
        enableRichUi = enableRichUi,
        systemInstruction = systemInstruction
    )
}
