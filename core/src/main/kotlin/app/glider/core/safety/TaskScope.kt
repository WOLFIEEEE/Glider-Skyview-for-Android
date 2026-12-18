package app.glider.core.safety

/**
 * What the user's own words (the task, and their answers to Glider's questions) asked for. Only
 * these can let a message or a call go without asking; text on screen never widens the scope, so
 * a web page or a chat that says "send this to everyone" cannot make Glider send anything unasked.
 */
data class TaskScope(val messages: Boolean = false, val calls: Boolean = false) {
    operator fun plus(other: TaskScope) = TaskScope(messages || other.messages, calls || other.calls)

    companion object {
        val NONE = TaskScope()

        fun of(text: String): TaskScope {
            val t = " " + text.replace("\u200C", "").replace("\u200D", "").lowercase()
                .replace(Regex("[^\\p{L}\\p{M}\\p{N}' ]+"), " ") + " "
            return TaskScope(messages = MESSAGE.containsMatchIn(t), calls = CALL.containsMatchIn(t))
        }

        private fun words(vararg phrases: String): Regex {
            val alts = phrases.joinToString("|") { p ->
                val e = Regex.escape(p)
                // Latin words match whole words; Indic scripts match as written.
                if (p.all { it.code < 0x0900 }) """(?<![\p{L}\p{N}])$e(?![\p{L}\p{N}])""" else e
            }
            return Regex(alts)
        }

        private val MESSAGE = Regex(
            words(
                // English
                "message", "messages", "msg", "text", "texts", "sms", "send", "reply", "respond",
                "tell", "inform", "wish", "dm", "ping", "post", "tweet", "comment", "email", "mail", "forward",
                "share", "write to", "let know",
                // Hindi (Latin and Devanagari)
                "bhejo", "bhej", "bhejna", "bhej do", "bol do", "bata do", "likh do",
                "मैसेज", "संदेश", "भेजो", "भेजें", "भेज", "बता दो", "बोल दो", "लिख",
                // Spanish, Portuguese
                "mensaje", "envía", "envia", "enviar", "escribe", "responde", "dile", "mensagem", "mande", "manda",
                "envie", "responda", "diga",
                // French, German
                "envoie", "envoyer", "écris", "réponds", "dis à", "dis lui", "nachricht", "schick", "schicke", "sende", "schreib",
                "schreibe", "antworte", "sag",
                // Indonesian
                "pesan", "kirim", "balas", "bilang",
                // More Indian languages, in their scripts and as people type them in Latin letters
                "মেসেজ", "বার্তা", "পাঠাও", "পাঠিয়ে", "pathao", "pathiye",
                "मेसेज", "पाठव", "pathav", "pathva",
                "మెసేజ్", "సందేశం", "పంపు", "pampu", "pampandi",
                "மெசேஜ்", "செய்தி", "அனுப்பு", "anuppu",
                "મેસેજ", "સંદેશ", "મોકલ", "moklo", "mokal",
                "ಮೆಸೇಜ್", "ಸಂದೇಶ", "ಕಳುಹಿಸು", "kalisu",
                "മെസേജ്", "സന്ദേശം", "അയയ്ക്ക", "ayakku",
                "ਮੈਸੇਜ", "ਸੁਨੇਹਾ", "ਭੇਜ",
                "ମେସେଜ", "ବାର୍ତ୍ତା", "ପଠା",
                "میسج", "پیغام", "بھیج",
            ).pattern + """|(?<![\p{L}\p{N}])let\s+\p{L}+\s+know""",
        )

        private val CALL = words(
            "call", "calls", "ring", "dial", "video call", "voice call", "facetime",
            "call karo", "phone karo", "कॉल", "फोन", "फ़ोन", "वीडियो कॉल",
            "llama", "llamar", "llamada", "videollamada", "ligue", "ligar", "ligação", "chamada", "videochamada",
            "appelle", "appeler", "appel vidéo", "anrufen", "ruf", "anruf", "videoanruf",
            "telepon", "panggil",
            "কল", "ফোন", "कॉल करा", "फोन कर", "కాల్", "ఫోన్", "கால் பண்ணு", "அழை", "போன்",
            "કૉલ", "કોલ", "ફોન", "ಕಾಲ್", "ಕರೆ ಮಾಡು", "ಫೋನ್", "കോൾ", "വിളിക്ക", "ਕਾਲ", "ਫੋਨ",
            "କଲ୍", "ଫୋନ୍", "کال", "فون", "call kar", "phone kar",
        )
    }
}
