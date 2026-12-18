package app.glider.core.phrases

import app.glider.core.people.ContactMatcher
import app.glider.core.people.Phonetic
import app.glider.core.people.Transliterate

/**
 * One entry of a person's phrasebook, written by their family: how they say something, as the
 * phone's recognizer writes it down from their voice, and what they mean by it.
 */
data class Phrase(
    /** How it is said: each recording adds the recognizer's text, so one entry can have several. */
    val said: List<String>,
    /** For a request, the task to run ("Call beta", "Play bhajans on YouTube"); for a word, its meaning. */
    val means: String,
    val kind: Kind = Kind.REQUEST,
    /** For words: a short explanation for the AI ("no, not"). */
    val note: String = "",
    /** From Glider's starter list, not yet checked by the family. */
    val starter: Boolean = false,
    val uses: Int = 0,
    val lastUsed: Long = 0,
) {
    enum class Kind { REQUEST, WORD }
}

/**
 * Glider's use of a phrasebook. A request said the way it was recorded runs its meaning directly;
 * every entry also helps the AI read the person's own words. Nothing here sends anything: the
 * planner decides what goes into the prompt.
 */
object Phrasebook {
    /** A request matches when the whole sentence fits one of its recordings this well (0 to 1). */
    const val MATCH = 0.82

    /** ...and fits clearly better than any request that means something else. */
    private const val LEAD = 0.05

    /** Words that only soften a request ("please", "ji", Marwari "नी" and "सा"); missing or extra, they cost little. */
    private val SOFT = setOf(
        "please", "plz", "ji", "jee", "sa", "saa", "hukum", "hukam", "ni", "nii", "na", "naa", "zara", "jara", "jaraa",
        "thoda", "thodaa", "thoro", "thodo", "re", "ri",
    )

    /**
     * Spellings that are one word for matching: the request endings a Hindi recognizer writes in
     * several ways for Marwari दयो ("please do"), and the like.
     */
    private val SAME = mapOf(
        "dayo" to "do", "diyo" to "do", "dyo" to "do", "dijo" to "do", "dijie" to "do",
        "dijiye" to "do", "devo" to "do", "deo" to "do", "de" to "do", "dena" to "do",
        "kardo" to "kar do", "lagado" to "lagaa do",
    )

    /** [said] is the recording that fit; [heard] the sentence (or recognizer guess) that matched it. */
    data class Match(val phrase: Phrase, val score: Double, val said: String, val heard: String = "")

    /** Below a match but this close, Glider asks "did you mean…?" and learns from a yes. */
    const val NEAR = 0.62

    /** The best clear match among the recognizer's guesses for one sentence. */
    fun matchAny(texts: List<String>, book: List<Phrase>): Match? =
        texts.mapNotNull { t -> match(t, book)?.let { it.copy(heard = t) } }.maxByOrNull { it.score }

    /** A request that is close to one of [texts] but not close enough to run without asking. */
    fun near(texts: List<String>, book: List<Phrase>): Match? =
        texts.mapNotNull { t -> best(t, book, NEAR)?.takeIf { it.score < MATCH }?.copy(heard = t) }.maxByOrNull { it.score }

    /** "आपका मतलब है: “भजन सुणा दयो”?", read back in her own words. */
    fun didYouMean(said: String, language: String?): String =
        if (language == "Hindi" || language == "Marwari") "आपका मतलब है: “$said”?" else "Did you mean “$said”?"

    /** How alike two sentences are, 0 to 1, for grouping the ones Glider did not know. */
    fun alike(a: String, b: String): Double = score(tokens(a), tokens(b))

    /** The request [text] is, when it clearly fits one; null otherwise. */
    fun match(text: String, book: List<Phrase>): Match? = best(text, book, MATCH)

    private fun best(text: String, book: List<Phrase>, threshold: Double): Match? {
        val spoken = tokens(text)
        if (spoken.isEmpty()) return null
        val scored = book.filter { it.kind == Phrase.Kind.REQUEST && it.means.isNotBlank() }
            .mapNotNull { p ->
                p.said.map { it to score(spoken, tokens(it)) }.maxByOrNull { it.second }?.let { (said, s) -> Match(p, s, said) }
            }
            .sortedByDescending { it.score }
        val best = scored.firstOrNull() ?: return null
        if (best.score < threshold) return null
        val rival = scored.drop(1).firstOrNull { !it.phrase.means.equals(best.phrase.means, ignoreCase = true) }
        return if (rival == null || best.score - rival.score >= LEAD) best else null
    }

    /**
     * How well [spoken] fits [said], 0 to 1: the words are lined up in order, a word costs what
     * it sounds unlike its partner, a missing or extra word costs 1 (a soft word 0.3).
     */
    fun score(spoken: List<String>, said: List<String>): Double {
        if (said.isEmpty()) return 0.0
        if (spoken == said) return 1.0
        val n = spoken.size
        val m = said.size
        val d = Array(n + 1) { DoubleArray(m + 1) }
        fun gap(w: String) = if (w in SOFT) 0.3 else 1.0
        for (i in 1..n) d[i][0] = d[i - 1][0] + gap(spoken[i - 1])
        for (j in 1..m) d[0][j] = d[0][j - 1] + gap(said[j - 1])
        // Below 0.75 two words are different words, not two spellings of one.
        fun swap(a: String, b: String) = ContactMatcher.similarity(a, b).let { if (it >= 0.75) 1 - it else 1.0 }
        for (i in 1..n) {
            for (j in 1..m) {
                var best = minOf(d[i - 1][j - 1] + swap(spoken[i - 1], said[j - 1]), d[i - 1][j] + gap(spoken[i - 1]), d[i][j - 1] + gap(said[j - 1]))
                // One word written as two, either way: "बजग्या" and "बज ग्या".
                if (i >= 2) best = minOf(best, d[i - 2][j - 1] + swap(spoken[i - 2] + spoken[i - 1], said[j - 1]))
                if (j >= 2) best = minOf(best, d[i - 1][j - 2] + swap(spoken[i - 1], said[j - 2] + said[j - 1]))
                d[i][j] = best
            }
        }
        val weight = maxOf(spoken.count { it !in SOFT }, said.count { it !in SOFT }, 1)
        return (1 - d[n][m] / weight).coerceIn(0.0, 1.0)
    }

    /**
     * [text] with the person's own words replaced by what they mean, for the quick commands that
     * need no AI: with छोरो meaning बेटा, "छोरो ने फोन लगा दयो" becomes "बेटा ने फोन लगा दयो".
     */
    fun expand(text: String, book: List<Phrase>): String {
        val words = book.filter { it.kind == Phrase.Kind.WORD && it.means.isNotBlank() }
            .flatMap { p -> p.said.filter { it.isNotBlank() && !it.trim().contains(' ') }.map { key(it) to p.means.trim() } }
            .toMap()
        if (words.isEmpty()) return text
        return text.split(Regex("\\s+")).joinToString(" ") { w ->
            val bare = w.trim(',', '.', '!', '?', '।')
            words[key(bare)]?.let { w.replace(bare, it) } ?: w
        }
    }

    /**
     * The entries to show the AI for [task], most useful first, within [maxChars]: the ones whose
     * words appear in the task, then the most used, then the newest. Starter entries nobody has
     * checked come last.
     */
    fun forPrompt(task: String, book: List<Phrase>, maxChars: Int): List<String> {
        val taskKeys = words(task).map(Phonetic::key).toSet()
        fun keys(p: Phrase) = p.said.flatMap(::words).map(Phonetic::key).toSet()
        // Words in many entries ("ने", "दयो") say little about which entry is meant.
        val common = book.flatMap { keys(it) }.groupingBy { it }.eachCount().filterValues { it > maxOf(3, book.size / 20) }.keys
        // Short words (ने, को, से, हो) carry little either.
        fun relevance(p: Phrase) = keys(p).count { it in taskKeys && it !in common && it.length > 2 }
        fun relevant(p: Phrase) = relevance(p) > 0
        val ordered = book.filter { it.means.isNotBlank() && it.said.any(String::isNotBlank) }
            .sortedWith(
                compareByDescending<Phrase> { relevance(it) }
                    .thenBy { it.starter }
                    .thenByDescending { it.uses }
                    .thenByDescending { it.lastUsed },
            )
        val out = mutableListOf<String>()
        var used = 0
        for (p in ordered) {
            val line = line(p)
            if (used + line.length > maxChars) {
                if (relevant(p)) continue else break
            }
            out += line
            used += line.length + 1
        }
        return out
    }

    /** One entry as the AI reads it. */
    fun line(p: Phrase): String {
        val said = p.said.filter(String::isNotBlank).take(2).joinToString(" / ") { "“${it.trim()}”" }
        return when (p.kind) {
            Phrase.Kind.WORD -> "$said = ${p.means.trim()}" + if (p.note.isNotBlank()) " (${p.note.trim()})" else ""
            Phrase.Kind.REQUEST -> "$said means: ${p.means.trim()}"
        }
    }

    /** Comparable words: Latin letters, lower case, no punctuation. Devanagari and Latin spellings meet here. */
    fun words(text: String): List<String> =
        Transliterate.toLatin(text).lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }

    private fun key(word: String): String = tokens(word).joinToString(" ") { Phonetic.key(it) }

    /** [words], with the spellings in [SAME] made one. */
    private fun tokens(text: String): List<String> = words(text).flatMap { (SAME[it] ?: it).split(' ') }
}
