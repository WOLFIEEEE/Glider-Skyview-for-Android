package app.glider.core.safety

/**
 * Glider never does anything with adult (sexual or explicit) content: such tasks, answers, typed
 * text, links and controls are refused. A word list in several languages; the planner prompt also
 * tells the model to refuse. It aims at explicit terms, so ordinary words like "Essex" or
 * "Sex Education" are not caught.
 */
object ContentFilter {
    const val REFUSAL = "Glider doesn’t do anything with adult content."

    fun isAdult(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        return SUBSTRINGS.any { t.contains(it) } || WORDS.containsMatchIn(t)
    }

    /** Parts of names and addresses that are explicit wherever they appear (pornhub.com, xvideos). */
    private val SUBSTRINGS = listOf(
        "porn", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "brazzers", "onlyfans", "chaturbate",
        "stripchat", "spankbang", "hentai", "पोर्न", "सेक्स वीडियो", "अश्लील", "चुदाई", "नंगी",
    )

    private val WORDS: Regex = run {
        val phrases = listOf(
            "nsfw", "xxx", "nudes", "nude photo", "nude photos", "nude pic", "nude pics", "nude video", "nude videos",
            "naked photo", "naked photos", "naked pics", "naked video", "naked videos",
            "sex video", "sex videos", "sexy video", "sexy videos", "sex chat", "sex cam", "sex story", "sex stories",
            "sex tape", "sexting", "have sex", "erotic", "erotica", "blowjob", "handjob", "cumshot", "milf",
            "camgirl", "camgirls", "strip tease", "striptease", "escort service", "escorts",
            "chudai", "nangi", "blue film", "desnuda", "desnudas", "desnudo", "nackt",
        )
        Regex(phrases.joinToString("|") { """(?<![\p{L}\p{N}])${Regex.escape(it)}(?![\p{L}\p{N}])""" })
    }
}
