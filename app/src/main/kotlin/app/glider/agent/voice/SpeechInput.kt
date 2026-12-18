package app.glider.agent.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.glider.agent.GliderApp

/** Push-to-talk with the phone's own speech recognizer. Must be used on the main thread. */
class SpeechInput(
    context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
    /** How loud the voice is right now, 0 to 1, for animation. */
    private val onLevel: (Float) -> Unit = {},
) {
    val available: Boolean = SpeechRecognizer.isRecognitionAvailable(context)
    private val recognizer: SpeechRecognizer? = if (available) SpeechRecognizer.createSpeechRecognizer(context) else null

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = onListening(true)
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = onListening(false)
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                first(partialResults)?.let(onPartial)
            }

            override fun onResults(results: Bundle?) {
                onListening(false)
                val text = first(results)
                if (text.isNullOrBlank()) onError("Didn’t catch that. Try again, a little closer to the phone.") else onFinal(text)
            }

            override fun onError(error: Int) {
                onListening(false)
                onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn’t catch that. Try again, a little closer to the phone."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Glider needs the microphone permission."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs the network."
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            "This phone can’t hear that language yet. Add it in Android’s speech settings, or pick another in Glider › Voice."
                        else -> "Speech recognition failed ($error)."
                    },
                )
            }
        })
    }

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    fun start() {
        val r = recognizer ?: return onError("This phone has no speech recognizer.")
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (GliderApp.settings.patientListening) {
            // For people who pause while they think: wait longer before deciding they have finished.
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_500L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 4_000L)
        }
        SpokenLanguage.of(GliderApp.settings.speechLanguage)?.let {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, it.listenAs)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, it.listenAs)
        }
        r.startListening(intent)
    }

    fun stop() {
        recognizer?.stopListening()
    }

    /** Stops without a result. */
    fun cancel() {
        recognizer?.cancel()
    }

    fun destroy() {
        recognizer?.destroy()
    }
}
