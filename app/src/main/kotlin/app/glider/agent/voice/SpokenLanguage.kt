package app.glider.agent.voice

import java.util.Locale

/**
 * A language Glider listens for and answers in. The phone's speech recognizer and voices do the
 * work; Glider only asks them for this language instead of the phone's.
 */
enum class SpokenLanguage(
    val tag: String,
    val english: String,
    val native: String,
    /** The recognizer and voice language: the closest one phones have, for a language they lack. */
    val listenAs: String = tag,
) {
    ENGLISH_INDIA("en-IN", "English (India)", "English"),
    HINDI("hi-IN", "Hindi", "हिन्दी"),
    /** No phone recognizer or voice knows Marwari; Hindi hears it well, and the model is told it is Marwari. */
    MARWARI("mwr-IN", "Marwari", "मारवाड़ी", listenAs = "hi-IN"),
    BENGALI("bn-IN", "Bengali", "বাংলা"),
    MARATHI("mr-IN", "Marathi", "मराठी"),
    TELUGU("te-IN", "Telugu", "తెలుగు"),
    TAMIL("ta-IN", "Tamil", "தமிழ்"),
    GUJARATI("gu-IN", "Gujarati", "ગુજરાતી"),
    KANNADA("kn-IN", "Kannada", "ಕನ್ನಡ"),
    MALAYALAM("ml-IN", "Malayalam", "മലയാളം"),
    PUNJABI("pa-IN", "Punjabi", "ਪੰਜਾਬੀ"),
    ODIA("or-IN", "Odia", "ଓଡ଼ିଆ"),
    URDU("ur-IN", "Urdu", "اردو"),
    ;

    val locale: Locale get() = Locale.forLanguageTag(listenAs)

    /** What the picker says under the name. */
    val note: String get() = if (listenAs == tag) english else "$english · heard and spoken with Hindi"

    companion object {
        /** The chosen language, or null for the phone's own language. */
        fun of(tag: String): SpokenLanguage? = entries.firstOrNull { it.tag == tag }
    }
}
