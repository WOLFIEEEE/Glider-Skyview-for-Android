package app.glider.agent.voice

import app.glider.core.phrases.Phrase
import app.glider.agent.people.Contacts
import android.os.Build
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
                lastHeard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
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
            // Several guesses: the phrasebook checks them all, and the second is often the right one.
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_GUESSES)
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
        if (Build.VERSION.SDK_INT >= 33) {
            // Android 13+: tell the recognizer what this person is likely to say. Recognizers that
            // support it hear these phrases and names far more reliably; others ignore the hint.
            val hints = expected()
            if (hints.isNotEmpty()) intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints))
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

    companion object {
        const val MAX_GUESSES = 5
        private const val MAX_HINTS = 100

        /** Every guess of the last result, best first. */
        @Volatile private var lastHeard: List<String> = emptyList()

        /** The recognizer's guesses for [task], when it is the text it last heard; else none. */
        fun guessesFor(task: String): List<String> = lastHeard.takeIf { it.firstOrNull() == task.trim() }.orEmpty()

        /** Phrasebook requests and words, nicknames, then contact names (already read), up to [MAX_HINTS]. */
        private fun expected(): List<String> {
            val s = GliderApp.settings
            val book = s.phrases.sortedByDescending { it.uses }
            val out = LinkedHashSet<String>()
            book.filter { it.kind == Phrase.Kind.REQUEST }.flatMap { it.said }.forEach { out += it }
            book.filter { it.kind == Phrase.Kind.WORD }.flatMap { it.said }.forEach { out += it }
            s.nicknames.forEach { out += it.nick; out += it.contactName }
            Contacts.peek().orEmpty().forEach { out += it.name }
            return out.filter { it.isNotBlank() && it.length <= 60 }.take(MAX_HINTS)
        }
    }
}
