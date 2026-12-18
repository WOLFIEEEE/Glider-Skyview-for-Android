package app.glider.core.people

import app.glider.core.commands.Contact

/**
 * Finds the contact a person meant: "मम्मी" finds "Mummy", "papa" finds "Papa Ji", "Raahul"
 * finds "Rahul". Names in Indian scripts are spelled out in Latin letters first, then compared
 * by how they sound, so a name said in Hindi matches a contact saved in English and the other
 * way round. Runs on the phone; nothing here is sent anywhere.
 */
object ContactMatcher {
    sealed interface Match {
        /** One person clearly fits. */
        data class Found(val contact: Contact) : Match

        /** Several fit about as well; ask which one (best first, at most [MAX_CHOICES]). */
        data class Several(val contacts: List<Contact>) : Match
        data object None : Match
    }

    const val MAX_CHOICES = 3

    /** A score at or above this counts as a match at all. */
    private const val CANDIDATE = 0.84

    /** The best must be at least this good, and this far ahead of the next, to call without asking. */
    private const val CLEAR = 0.93
    private const val LEAD = 0.06

    /** Words that are politeness, not the name: "Papa ji", "Sharma sahab", "Dr Mehta". */
    private val POLITE = setOf("ji", "jee", "sahab", "saheb", "sahib", "sir", "madam", "mam", "maam", "mr", "mrs", "ms", "dr", "shri", "sri", "smt", "bhai", "didi", "uncle", "aunty", "auntie",
        // Marwari: "Papa sa", "Bhabhi sa", "Dada hukum".
        "sa", "saa", "hukum", "hukam", "hukm")

    fun match(query: String, contacts: List<Contact>): Match {
        val q = words(query)
        if (q.isEmpty() || contacts.isEmpty()) return Match.None
        val qJoined = q.joinToString(" ")
        fun variants(c: Contact) = (c.nicknames + c.name).map(::words).filter { it.isNotEmpty() }
        fun pick(found: List<Contact>): Match? = when (found.size) {
            0 -> null
            1 -> Match.Found(found.single())
            else -> Match.Several(found.take(MAX_CHOICES))
        }

        // From surest to loosest; the first step that finds anyone decides.
        val nickname = contacts.filter { c -> c.nicknames.any { words(it).joinToString(" ") == qJoined } }
        val wholeName = contacts.filter { c -> variants(c).any { it.joinToString(" ") == qJoined } }
        val sameWords = contacts.filter { c -> variants(c).any { v -> q.all { it in v } } }
        val qKeys = q.map(Phonetic::key)
        val sameSound = contacts.filter { c -> variants(c).any { v -> v.map(Phonetic::key).let { keys -> qKeys.all { it in keys } } } }
        for (step in listOf(nickname, wholeName, sameWords, sameSound)) pick(step)?.let { return it }

        val scored = contacts.map { it to score(q, it) }.filter { it.second >= CANDIDATE }.sortedByDescending { it.second }
        if (scored.isEmpty()) return Match.None
        val best = scored[0].second
        val second = scored.getOrNull(1)?.second ?: 0.0
        return if (best >= CLEAR && best - second >= LEAD) {
            Match.Found(scored[0].first)
        } else {
            // Only the ones about as good as the best: "Did you mean ...?"
            Match.Several(scored.filter { it.second >= best - LEAD }.take(MAX_CHOICES).map { it.first })
        }
    }

    /**
     * How well the words the user said fit a contact, 0 to 1. Every word said must fit some word
     * of the name (or a nickname); words of the name that were not said cost a little, so "Rahul"
     * fits "Rahul Sharma" well, and fits "Rahul" a bit better.
     */
    fun score(query: List<String>, contact: Contact): Double =
        (contact.nicknames + contact.name).maxOf { variant ->
            val v = words(variant)
            if (v.isEmpty()) {
                0.0
            } else {
                val perWord = query.map { qw -> v.maxOf { similarity(qw, it) } }
                val fit = perWord.min() * 0.7 + perWord.average() * 0.3
                val unsaid = (v.size - query.size).coerceAtLeast(0)
                fit - 0.01 * unsaid
            }
        }

    /** A name as comparable words: Latin letters, lower case, politeness and punctuation dropped. */
    fun words(name: String): List<String> =
        Transliterate.toLatin(name).lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() && it !in POLITE }

    /** How alike two words sound, 0 to 1. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val ka = Phonetic.key(a)
        val kb = Phonetic.key(b)
        if (ka == kb) return 0.97
        val jw = jaroWinkler(ka, kb)
        // The consonants carry a name in Indian languages; vowels are where spellings differ.
        val sa = Phonetic.skeleton(ka)
        val sb = Phonetic.skeleton(kb)
        val same = sa.length >= 2 && sa == sb && ka.first() == kb.first()
        return if (same) maxOf(jw, 0.94) else jw
    }

    fun jaroWinkler(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val range = (maxOf(a.length, b.length) / 2 - 1).coerceAtLeast(0)
        val aHit = BooleanArray(a.length)
        val bHit = BooleanArray(b.length)
        var matches = 0
        for (i in a.indices) {
            val lo = (i - range).coerceAtLeast(0)
            val hi = (i + range + 1).coerceAtMost(b.length)
            for (j in lo until hi) {
                if (!bHit[j] && a[i] == b[j]) {
                    aHit[i] = true
                    bHit[j] = true
                    matches++
                    break
                }
            }
        }
        if (matches == 0) return 0.0
        var t = 0
        var k = 0
        for (i in a.indices) {
            if (!aHit[i]) continue
            while (!bHit[k]) k++
            if (a[i] != b[k]) t++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / a.length + m / b.length + (m - t / 2.0) / m) / 3.0
        var prefix = 0
        while (prefix < minOf(4, a.length, b.length) && a[prefix] == b[prefix]) prefix++
        return jaro + prefix * 0.1 * (1 - jaro)
    }
}

/** A spelling-independent form of a romanized Indian or English name. */
object Phonetic {
    private val RULES = listOf(
        "chh" to "c", "ch" to "c", "sh" to "s", "ph" to "f", "bh" to "b", "kh" to "k", "gh" to "g",
        "jh" to "j", "th" to "t", "dh" to "d", "ck" to "k", "w" to "v", "z" to "j", "q" to "k",
        "x" to "ks", "ee" to "i", "ii" to "i", "ie" to "i", "ea" to "i", "oo" to "u", "uu" to "u",
        "aa" to "a", "ou" to "o", "au" to "o", "ai" to "e", "ay" to "e",
    )

    fun key(word: String): String {
        var s = word.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        if (s.isEmpty()) return word.lowercase()
        for ((from, to) in RULES) s = s.replace(from, to)
        s = s.replace(Regex("c(?![aeiou])"), "k") // a hard c, as in "Vicky"
        s = s.replace(Regex("y$"), "i")
        s = s.replace(Regex("(.)\\1+"), "$1")
        // Hindi drops a final short a: "Rama" and "Ram" are the same name.
        if (s.length > 3 && s.endsWith("a")) s = s.dropLast(1)
        // An English u often stands for a Hindi short a: "Mummy" is मम्मी, "Sunny" is सनी.
        return s.replace('u', 'a')
    }

    /** The consonants only, in order, with repeats merged. */
    fun skeleton(key: String): String =
        key.filter { it !in "aeiouy" }.replace(Regex("(.)\\1+"), "$1")
}

/**
 * Indian scripts to Latin letters, roughly as people write names in English. The Unicode blocks
 * of the Brahmic scripts share one layout, so every script is read as Devanagari first.
 */
object Transliterate {
    private const val VIRAMA = '्'

    private val VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ii", 'उ' to "u", 'ऊ' to "uu", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e", 'ऎ' to "e", 'ऒ' to "o",
    )
    private val SIGNS = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ii", 'ु' to "u", 'ू' to "uu", 'ृ' to "ri", 'े' to "e",
        'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e", 'ॆ' to "e", 'ॊ' to "o",
    )
    private val CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh",
        'ज' to "j", 'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh",
        'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'ऩ' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r",
        'ऱ' to "r", 'ल' to "l", 'ळ' to "l", 'ऴ' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh",
        'स' to "s", 'ह' to "h", '\u0958' to "q", '\u0959' to "kh", '\u095A' to "g", '\u095B' to "z", '\u095C' to "r",
        '\u095D' to "rh", '\u095E' to "f", '\u095F' to "y",
    )

    /** [text] with Indian-script letters spelled in Latin; everything else is kept. */
    fun toLatin(text: String): String {
        val dev = text.map(::asDevanagari)
        val out = StringBuilder()
        var i = 0
        while (i < dev.size) {
            val c = dev[i]
            val base = CONSONANTS[c]
            when {
                base != null -> {
                    out.append(base)
                    var j = i + 1
                    if (j < dev.size && dev[j] == '़') j++ // nukta
                    val next = dev.getOrNull(j)
                    when {
                        next == VIRAMA -> j++
                        next != null && SIGNS.containsKey(next) -> {
                            out.append(SIGNS.getValue(next))
                            j++
                        }
                        // The inherent a, which Hindi drops at the end of a word.
                        next != null && (isLetter(next) || next == 'ं' || next == 'ँ' || next == 'ः') -> out.append('a')
                    }
                    i = j
                    continue
                }
                VOWELS.containsKey(c) -> out.append(VOWELS.getValue(c))
                SIGNS.containsKey(c) -> out.append(SIGNS.getValue(c))
                c == 'ं' || c == 'ँ' -> out.append('n')
                c == 'ः' -> out.append('h')
                c == VIRAMA || c == '़' -> Unit
                c in '०'..'९' -> out.append('0' + (c - '०'))
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private fun isLetter(c: Char) = CONSONANTS.containsKey(c) || VOWELS.containsKey(c)

    /** A letter of Bengali, Gurmukhi, Gujarati, Odia, Tamil, Telugu, Kannada or Malayalam as Devanagari. */
    private fun asDevanagari(c: Char): Char =
        if (c in 'ঀ'..'ൿ') (0x0900 + (c.code and 0x7F)).toChar() else c
}
