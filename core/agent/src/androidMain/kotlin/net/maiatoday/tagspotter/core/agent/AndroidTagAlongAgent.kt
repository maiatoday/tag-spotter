package net.maiatoday.tagspotter.core.agent

import com.google.adk.firebase.models.Firebase
import com.google.adk.kt.runners.Runner
import com.google.adk.kt.tools.BaseTool
import com.google.firebase.Firebase as FirebaseApp
import com.google.firebase.ai.ai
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

fun createAndroidFirebaseModel(
    modelName: String = TagAlongAgentFactory.DEFAULT_MODEL_NAME
): Firebase {
    return Firebase.create(modelName, FirebaseApp.ai)
}

fun createAndroidChatTitleGenerator(
    modelName: String = TagAlongAgentFactory.DEFAULT_MODEL_NAME
): ChatTitleGenerator {
    val lock = Any()
    var cachedModel: Firebase? = null
    return LlmChatTitleGenerator {
        synchronized(lock) {
            cachedModel ?: createAndroidFirebaseModel(modelName).also { cachedModel = it }
        }
    }
}

fun createAndroidTagAlongRunner(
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
    val model = createAndroidFirebaseModel(modelName)
    val tools = StreetArtTools(hybridSpotRepository, locationProvider)
    return TagAlongAgentFactory.createRunner(
        model = model,
        streetArtTools = tools,
        catalogSchemaJson = catalogSchemaJson,
        enableRichUi = enableRichUi,
        systemInstruction = systemInstruction
    )
}
