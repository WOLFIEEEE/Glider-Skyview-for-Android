package app.glider.core

import app.glider.core.wake.WakeWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WakeWordsTest {
    private fun result(vararg words: Pair<String, Double>) =
        """{"result":[${words.joinToString(",") { """{"conf":${it.second},"end":1.0,"start":0.5,"word":"${it.first}"}""" }}],"text":"${words.joinToString(" ") { it.first }}"}"""

    @Test
    fun phrasesComeFromTheNameAndTheRecordings() {
        assertEquals(listOf("glider", "hey glider", "glide her"), WakeWords.phrases("Glider!", listOf("Glide her", "[unk]", ""), hindi = false))
        assertEquals(listOf("ग्लाइडर", "हे ग्लाइडर"), WakeWords.phrases("Glider", emptyList(), hindi = true))
        assertEquals(listOf("सखी", "हे सखी"), WakeWords.phrases("सखी", emptyList(), hindi = true))
        assertEquals("""["glider","hey glider","[unk]"]""", WakeWords.grammar(listOf("glider", "hey glider")))
    }

    @Test
    fun onlyAConfidentPhraseWakes() {
        val phrases = listOf("glider", "hey glider")
        val sure = WakeWords.minConfidence(1)
        assertEquals("hey glider", WakeWords.detect(result("hey" to 0.97, "glider" to 0.95), phrases, sure))
        assertEquals("glider", WakeWords.detect(result("[unk]" to 1.0, "glider" to 0.9), phrases, sure))
        assertNull(WakeWords.detect(result("glider" to 0.5), phrases, sure))
        assertNull(WakeWords.detect(result("[unk]" to 1.0), phrases, sure))
        assertNull(WakeWords.detect("""{"text":""}""", phrases, sure))
        assertNull(WakeWords.detect("""{"partial":"glider"}""", phrases, sure))
        assertNull(WakeWords.detect("not json", phrases, sure))
        // Sensitivity changes how sure it must be.
        assertEquals("glider", WakeWords.detect(result("glider" to 0.7), phrases, WakeWords.minConfidence(2)))
        assertNull(WakeWords.detect(result("glider" to 0.9), phrases, WakeWords.minConfidence(0)))
    }

    @Test
    fun theHeardTextIsReadForSetup() {
        assertEquals("glide her", WakeWords.text("""{"text":"Glide her"}"""))
        assertEquals("", WakeWords.text("oops"))
    }
}
