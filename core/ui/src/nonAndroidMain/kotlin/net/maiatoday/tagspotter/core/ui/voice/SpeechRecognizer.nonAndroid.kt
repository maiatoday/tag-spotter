package net.maiatoday.tagspotter.core.ui.voice

import androidx.compose.runtime.Composable

actual val isSpeechRecognitionSupported: Boolean = false

@Composable
actual fun rememberSpeechRecognizerLauncher(
    prompt: String?,
    onResult: (String) -> Unit
): () -> Unit {
    return {
        println("Speech recognition is not supported on this platform.")
    }
}
