package app.glider.agent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as TtsVoice
import app.glider.agent.GliderApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Glider's spoken voice: the phone's own text-to-speech, nothing sent anywhere by Glider. For each
 * reply it picks the best installed voice for that text's language (a Hindi reply gets a Hindi
 * voice), lowers music while it talks, and stays quiet during calls.
 */
class Voice(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tts: TextToSpeech? = null
    private var ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private var focus: AudioFocusRequest? = null
    private val voices = HashMap<String, TtsVoice?>()

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Starts the speech engine early, so the first words come without a pause. */
    fun warm() {
        if (tts != null) return
        tts = TextToSpeech(app) { status -> configure(status == TextToSpeech.SUCCESS) }
    }

    private fun configure(ok: Boolean) {
        val engine = tts
        if (!ok || engine == null) {
            ready.complete(false)
            return
        }
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
        ready.complete(true)
    }

    private fun finished(id: String?) {
        id?.let { waiting.remove(it)?.complete(Unit) }
        if (waiting.isEmpty()) scope.launch { releaseFocus() }
    }

    /** True while Glider is talking, so "Hey Glider" does not wake on Glider's own voice. */
    val speaking: Boolean get() = waiting.isNotEmpty()

    /** Says [text] without waiting. */
    fun speak(text: String) {
        scope.launch { speakAndWait(text) }
    }

    /** Says [text] and returns when it has been said (or could not be), at most [maxMs]. */
    suspend fun speakAndWait(text: String, maxMs: Long = 20_000) {
        val words = spoken(text)
        if (words.isEmpty() || audio.mode != AudioManager.MODE_NORMAL) return // never talk over a call
        warm()
        if (withTimeoutOrNull(4_000) { ready.await() } != true) return
        val engine = tts ?: return
        engine.setSpeechRate(GliderApp.settings.voiceSpeed)
        voiceFor(engine, words)?.let { runCatching { engine.voice = it } }
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        waiting[id] = done
        takeFocus()
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) }
        if (engine.speak(words, TextToSpeech.QUEUE_ADD, params, id) != TextToSpeech.SUCCESS) {
            finished(id)
            return
        }
        withTimeoutOrNull(maxMs) { done.await() }
    }

    /** Stops talking at once. */
    fun stop() {
        runCatching { tts?.stop() }
        waiting.keys.toList().forEach { finished(it) }
    }

    /** Reply text as it should sound: no quotes, markup or symbols read out loud. */
    private fun spoken(text: String): String =
        text.replace(Regex("[*_`#>\\[\\]{}|~^]"), " ")
            .replace('“', ' ').replace('”', ' ').replace('"', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(400)

    /** The best installed voice for the language [text] is written in, or null for the engine's default. */
    private fun voiceFor(engine: TextToSpeech, text: String): TtsVoice? {
        val language = languageOf(text)
        val chosen = SpokenLanguage.of(GliderApp.settings.speechLanguage)?.locale
        val wanted = when (language) {
            chosen?.language -> chosen
            Locale.getDefault().language -> Locale.getDefault()
            else -> Locale.forLanguageTag(language)
        }
        return voices.getOrPut(wanted.toLanguageTag()) {
            runCatching {
                engine.voices
                    ?.filter { it.locale.language == wanted.language }
                    ?.filterNot { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features }
                    ?.sortedWith(
                        compareByDescending<TtsVoice> { it.locale.country == wanted.country }
                            .thenByDescending { !it.isNetworkConnectionRequired } // works offline, starts faster
                            .thenByDescending { it.quality }
                            .thenBy { it.latency },
                    )
                    ?.firstOrNull()
            }.getOrNull()
        }
    }

    /**
     * The language a reply's script suggests. A script several languages share (Devanagari for
     * Hindi and Marathi, Arabic for Urdu) goes to the chosen language when it uses that script;
     * Latin text uses the chosen language, or the phone's.
     */
    private fun languageOf(text: String): String {
        val chosen = SpokenLanguage.of(GliderApp.settings.speechLanguage)?.locale?.language
        val script = scriptLanguage(text) ?: return chosen ?: Locale.getDefault().language
        return when {
            script == "hi" && chosen == "mr" -> "mr"
            script == "ar" && chosen == "ur" -> "ur"
            else -> script
        }
    }

    private fun scriptLanguage(text: String): String? {
        for (ch in text) {
            when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.DEVANAGARI -> return "hi"
                Character.UnicodeScript.ORIYA -> return "or"
                Character.UnicodeScript.BENGALI -> return "bn"
                Character.UnicodeScript.TAMIL -> return "ta"
                Character.UnicodeScript.TELUGU -> return "te"
                Character.UnicodeScript.GUJARATI -> return "gu"
                Character.UnicodeScript.KANNADA -> return "kn"
                Character.UnicodeScript.MALAYALAM -> return "ml"
                Character.UnicodeScript.GURMUKHI -> return "pa"
                Character.UnicodeScript.ARABIC -> return "ar"
                Character.UnicodeScript.CYRILLIC -> return "ru"
                Character.UnicodeScript.HANGUL -> return "ko"
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "ja"
                Character.UnicodeScript.HAN -> return "zh"
                Character.UnicodeScript.THAI -> return "th"
                Character.UnicodeScript.HEBREW -> return "he"
                Character.UnicodeScript.GREEK -> return "el"
                else -> Unit
            }
        }
        return null
    }

    private fun takeFocus() {
        if (focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
        runCatching { audio.requestAudioFocus(request) }
        focus = request
    }

    private fun releaseFocus() {
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
    }
}
