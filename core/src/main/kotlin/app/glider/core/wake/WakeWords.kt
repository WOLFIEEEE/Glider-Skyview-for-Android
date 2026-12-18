package app.glider.core.wake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The phrases "Hey Glider" listens for, and whether a recognizer result is one of them. The
 * recognizer is limited to these phrases (plus "unknown"), so it cannot write down anything else
 * it hears; a phrase counts only when every word of it was heard with enough confidence.
 */
object WakeWords {
    private val json = Json { ignoreUnknownKeys = true }

    /** The Hindi model spells its words in Devanagari. */
    private val HINDI = mapOf("glider" to "ग्लाइडर", "hey" to "हे", "hi" to "हाय")

    /**
     * The name as typed, "hey" + the name, and how the recognizer heard the user say it in their
     * recordings. Words the model does not know are dropped by the recognizer; the recordings
     * give it words it does know.
     */
    fun phrases(name: String, heard: Collection<String>, hindi: Boolean): List<String> {
        val n = normalize(name).split(' ').joinToString(" ") { if (hindi) HINDI[it] ?: it else it }
        val hey = if (hindi) "हे" else "hey"
        return (listOf(n, "$hey $n") + heard.map(::normalize))
            .filter { it.isNotBlank() && it != "[unk]" }
            .distinct()
    }

    /** The recognizer's grammar: the phrases, and "[unk]" for everything else. */
    fun grammar(phrases: List<String>): String =
        (phrases + "[unk]").joinToString(",", "[", "]") { "\"" + it.replace("\\", "").replace("\"", "") + "\"" }

    /** How sure each word must be: 0 wakes only when very sure, 2 wakes more easily. */
    fun minConfidence(sensitivity: Int): Double = when (sensitivity) {
        0 -> 0.93
        2 -> 0.65
        else -> 0.8
    }

    /**
     * The phrase a final recognizer result (with words and confidences) holds, or null. Words
     * must appear in order and next to each other, each at least [minConf] sure.
     */
    fun detect(resultJson: String, phrases: List<String>, minConf: Double): String? {
        val obj = runCatching { json.parseToJsonElement(resultJson).jsonObject }.getOrNull() ?: return null
        val words = (obj["result"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return null).mapNotNull { w ->
            val o = w as? JsonObject ?: return@mapNotNull null
            val word = o["word"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            word to (o["conf"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
        }
        // Longest phrase first, so "hey glider" wins over "glider".
        for (phrase in phrases.sortedByDescending { it.length }) {
            val want = phrase.split(' ').filter { it.isNotEmpty() }
            if (want.isEmpty() || want.size > words.size) continue
            for (start in 0..words.size - want.size) {
                val run = words.subList(start, start + want.size)
                if (run.map { it.first } == want && run.all { it.second >= minConf }) return phrase
            }
        }
        return null
    }

    /** The text of a recognizer result: what it heard, for the name setup. */
    fun text(resultJson: String): String =
        runCatching { json.parseToJsonElement(resultJson).jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            ?.let(::normalize).orEmpty()

    fun normalize(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}\\[\\] ]+"), " ").replace(Regex("\\s+"), " ").trim()
}
