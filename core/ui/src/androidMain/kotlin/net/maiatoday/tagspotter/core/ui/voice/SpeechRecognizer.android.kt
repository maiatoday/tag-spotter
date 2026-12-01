package net.maiatoday.tagspotter.core.ui.voice

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import net.maiatoday.tagspotter.core.ui.R
import java.util.Locale

actual val isSpeechRecognitionSupported: Boolean = true

@Composable
actual fun rememberSpeechRecognizerLauncher(
    prompt: String?,
    onResult: (String) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    val currentPrompt by rememberUpdatedState(prompt)
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val results = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val spokenText = results?.firstOrNull().orEmpty()
                if (spokenText.isNotEmpty()) {
                    currentOnResult(spokenText)
                }
            }
        }
    )
    return {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                currentPrompt ?: context.getString(R.string.recognizer_prompt)
            )
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                context.getString(R.string.speech_recognition_unsupported),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
