package app.glider.core.agent

import java.time.ZonedDateTime

/**
 * What Glider says for "what time is it?" and "what is the date?", worked out on the phone, in
 * Hindi for Hindi and Marwari speakers (the way people say the time: सवा, साढ़े, पौने) and in
 * English otherwise.
 */
object Telling {
    private val HINDI = setOf("Hindi", "Marwari")
    private val DAYS_HI = listOf("सोमवार", "मंगलवार", "बुधवार", "गुरुवार", "शुक्रवार", "शनिवार", "रविवार")
    private val MONTHS_HI = listOf("जनवरी", "फ़रवरी", "मार्च", "अप्रैल", "मई", "जून", "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर")
    private val DAYS_EN = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val MONTHS_EN = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    fun time(now: ZonedDateTime, language: String?): String {
        val h = now.hour
        val m = now.minute
        if (language !in HINDI) {
            val part = when (h) {
                in 5..11 -> "in the morning"
                in 12..16 -> "in the afternoon"
                in 17..20 -> "in the evening"
                else -> "at night"
            }
            return "It's %d:%02d %s.".format(twelve(h), m, part)
        }
        // The hour the time is said against: "पौने चार" is 3:45.
        val next = twelve(h + 1)
        val part = { hour: Int ->
            when (hour % 24) {
                in 4..11 -> "सुबह"
                in 12..15 -> "दोपहर"
                in 16..19 -> "शाम"
                else -> "रात"
            }
        }
        return when (m) {
            0 -> "अभी ${part(h)} के ${twelve(h)} बजे हैं।"
            15 -> "अभी ${part(h)} के सवा ${twelve(h)} बजे हैं।"
            30 -> "अभी ${part(h)} के " + when (twelve(h)) {
                1 -> "डेढ़"
                2 -> "ढाई"
                else -> "साढ़े ${twelve(h)}"
            } + " बजे हैं।"
            45 -> "अभी ${part(h + 1)} के पौने " + (if (next == 2) "दो" else "$next") + " बजे हैं।"
            else -> "अभी ${part(h)} के ${twelve(h)} बजकर $m मिनट हुए हैं।"
        }
    }

    fun date(now: ZonedDateTime, language: String?): String {
        val day = now.dayOfWeek.value - 1
        val month = now.monthValue - 1
        return if (language in HINDI) {
            "आज ${DAYS_HI[day]}, ${now.dayOfMonth} ${MONTHS_HI[month]} है।"
        } else {
            "Today is ${DAYS_EN[day]}, ${now.dayOfMonth} ${MONTHS_EN[month]}."
        }
    }

    private fun twelve(hour: Int): Int = (hour % 12).let { if (it == 0) 12 else it }
}

/** Yes or no in the words people answer with, in English, Hindi and Marwari. */
object Answers {
    private val YES = setOf(
        "yes", "yeah", "yep", "ok", "okay", "sure", "right", "correct", "haan", "han", "ha", "haa", "hanji", "haanji",
        "ji", "jee", "hukum", "hukam", "sahi", "theek", "thik", "bilkul", "chalega", "kar", "karo",
        "हाँ", "हां", "हा", "जी", "हुकम", "सही", "ठीक", "बिल्कुल", "बिलकुल", "करो", "कर",
    )
    private val NO = setOf(
        "no", "nope", "nahi", "nahin", "nai", "na", "naa", "koni", "mat", "galat",
        "नहीं", "नही", "नई", "ना", "कोनी", "मत", "गलत",
    )

    /** True only for a clear yes; anything else, a no included, is false. */
    fun isYes(answer: String?): Boolean {
        val words = answer.orEmpty().lowercase().split(Regex("[^\\p{L}\\p{M}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.any { it in NO }) return false
        return words.any { it in YES }
    }
}
