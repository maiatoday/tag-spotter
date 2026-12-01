package net.maiatoday.tagspotter.core.ui.voice

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import net.maiatoday.tagspotter.core.ui.res.TagRes
import org.jetbrains.compose.resources.stringResource

expect val isSpeechRecognitionSupported: Boolean

@Composable
expect fun rememberSpeechRecognizerLauncher(
    prompt: String? = null,
    onResult: (String) -> Unit
): () -> Unit

fun appendSpokenText(currentText: String, spokenText: String): String {
    val cleaned = spokenText.trim()
    if (cleaned.isEmpty()) return currentText
    return when {
        currentText.isBlank() -> cleaned
        currentText.endsWith(" ") -> "$currentText$cleaned"
        else -> "$currentText $cleaned"
    }
}

@Composable
fun VoiceInputButton(
    onVoiceResult: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prompt: String? = null,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.primary
) {
    val speechLauncher = rememberSpeechRecognizerLauncher(
        prompt = prompt,
        onResult = onVoiceResult
    )
    IconButton(
        onClick = speechLauncher,
        enabled = enabled,
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.Default.Mic,
            contentDescription = contentDescription ?: stringResource(TagRes.string.content_desc_voice_input),
            tint = tint
        )
    }
}
