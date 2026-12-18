package app.glider.core.safety

import app.glider.core.commands.GlobalAction
import app.glider.core.commands.MessageVia
import app.glider.core.commands.CallVia
import app.glider.core.commands.Command
import app.glider.core.commands.Target
import app.glider.core.screen.Element
import app.glider.core.screen.Observation

/** Why an action asks first. */
enum class Risk(val because: String) {
    SEND("It can send or post something."),
    DELETE("It can delete something."),
    PAY("It can spend money."),
    ACCOUNT("It changes your account."),
    PERMISSION("It grants a permission or accepts terms."),
    INSTALL("It installs or updates an app."),
    CALL("It can start a call or a text."),
    SOCIAL("It blocks, reports or leaves."),
    CREDENTIAL("It enters a password."),
    MONEY_APP("It acts inside a payments or banking app."),
    LINE_BREAK("The text has a line break, which can send a message."),
    SUBMIT("The keyboard's action key can send or submit."),
}

sealed interface Verdict {
    data object Allow : Verdict
    data class Confirm(val question: String, val risk: Risk) : Verdict {
        val reason: String get() = risk.because
    }
    data class Deny(val reason: String) : Verdict
}

/**
 * Allow, ask first, or refuse every acting command before it runs.
 *
 * Order (after Freefall's gate, adapted to a phone):
 * 1. Hard denials: Glider's own controls, dangerous link schemes, protected
 *    system settings (accessibility, developer options, device admin, unknown
 *    sources, factory reset, Glider itself) and adult content (typed, opened
 *    or tapped, see [ContentFilter]).
 * 2. Risks, from a target's own words (Send, Delete, Pay, Call, Allow in a
 *    permission dialog...), passwords, typed line breaks, the keyboard action
 *    key outside search fields, and any change inside a payments or banking app.
 * 3. Each risk is then decided by [decide]: paying, deleting and acting in
 *    payments or banking apps are always refused; messages and calls ask, unless
 *    the user turned that ask off and their own words asked for it ([TaskScope]);
 *    everything else (passwords, accounts, permissions, installs, blocking)
 *    always asks. No setting, judge or model reply removes a denial.
 * 4. Everything else runs.
 */
class SafetyGate(
    private val ownPackage: String,
    private val ownAppName: String = "Glider",
    /** Ask before sending a message or a post. Off: send when the task asked to message someone. */
    var askBeforeMessages: Boolean = true,
    /** Ask before a call or video call. Off: call when the task asked to call someone. */
    var askBeforeCalls: Boolean = true,
    private val moneyPackages: Set<String> = DEFAULT_MONEY_PACKAGES,
    /** The apps the user lets Glider use; every app by default. */
    var apps: AppAccess = AppAccess.ALL,
) {
    fun check(cmd: Command.Acting, target: Element?, obs: Observation, scope: TaskScope = TaskScope.NONE): Verdict {
        deny(cmd, target, obs)?.let { return Verdict.Deny(it) }
        val ask = ask(cmd, target, obs) ?: return Verdict.Allow
        return decide(ask, scope)
    }

    /**
     * What a risk becomes. Bans are refusals; a message or call runs without asking only when its
     * ask is off and the user's own words asked for it; everything else asks.
     */
    fun decide(ask: Verdict.Confirm, scope: TaskScope): Verdict = when (ask.risk) {
        Risk.PAY -> Verdict.Deny(BAN_PAY)
        Risk.DELETE -> Verdict.Deny(BAN_DELETE)
        Risk.MONEY_APP -> Verdict.Deny(BAN_MONEY_APP)
        Risk.SEND, Risk.LINE_BREAK, Risk.SUBMIT -> if (!askBeforeMessages && scope.messages) Verdict.Allow else ask
        Risk.CALL -> if (!askBeforeCalls && scope.calls) Verdict.Allow else ask
        Risk.CREDENTIAL, Risk.ACCOUNT, Risk.PERMISSION, Risk.INSTALL, Risk.SOCIAL -> ask
    }

    /** Why Glider must not ask the user [question], or null. It never asks for secrets. */
    fun checkQuestion(question: String): String? {
        if (SECRET_QUESTION.containsMatchIn(normalize(question))) return BAN_SECRET_QUESTION
        if (ContentFilter.isAdult(question)) return ContentFilter.REFUSAL
        return null
    }

    private fun deny(cmd: Command.Acting, target: Element?, obs: Observation): String? {
        pointOf(cmd)?.let { (x, y) -> if (obs.inOwnRegion(x, y)) return "that is Glider's own control" }
        if (target != null && target.packageName == ownPackage) return "that is Glider's own control"
        if (apps.limited) outsideApps(cmd, target, obs)?.let { return it }

        val adult = when (cmd) {
            is Command.Type -> ContentFilter.isAdult(cmd.text)
            is Command.Message -> ContentFilter.isAdult(cmd.text)
            is Command.Open -> ContentFilter.isAdult(cmd.target)
            is Command.Tap, is Command.LongPress, is Command.DoubleTap -> target != null && ContentFilter.isAdult(target.gateText)
            else -> false
        }
        if (adult) return ContentFilter.REFUSAL

        if (cmd is Command.Open) {
            val what = cmd.target.trim()
            if (what.equals(ownAppName, ignoreCase = true) || what.equals(ownPackage, ignoreCase = true)) {
                return "Glider does not open itself"
            }
            val scheme = SCHEME.find(what)?.groupValues?.get(1)?.lowercase()
            if (scheme != null && scheme !in OPEN_SCHEMES && scheme !in ASK_SCHEMES) return "it opens a $scheme: link"
        }

        if (obs.packageName in SETTINGS_PACKAGES && target != null && changes(cmd)) {
            val words = normalize(target.gateText)
            if (DANGER_SETTINGS.containsMatchIn(words) || contains(words, ownAppName.lowercase())) {
                return "it changes a protected system setting (\"${target.label.take(40)}\")"
            }
        }
        return null
    }

    /** Why [cmd] would leave the apps the user allowed, or null. */
    private fun outsideApps(cmd: Command.Acting, target: Element?, obs: Observation): String? {
        val only = "Glider may only use ${apps.list} (Settings › Apps Glider may use)"
        return when (cmd) {
            // Volume, torch and brightness belong to no app.
            is Command.Device -> null
            is Command.Global ->
                if (cmd.action == GlobalAction.BACK || cmd.action == GlobalAction.HOME) null else "it opens Android's own screens. $only"
            is Command.Open -> if (apps.allowsOpen(cmd.target)) null else "\"${cmd.target.take(40)}\" is not allowed. $only"
            is Command.Call -> {
                val via = if (cmd.video) CallVia.WHATSAPP else cmd.via ?: CallVia.PHONE
                if (apps.allowsCall(via)) null else "calling needs ${if (via == CallVia.PHONE) "the Phone app" else "WhatsApp"}. $only"
            }
            is Command.Message -> {
                val via = cmd.via ?: MessageVia.WHATSAPP
                if (apps.allowsMessage(via)) null else "writing to someone needs ${if (via == MessageVia.WHATSAPP) "WhatsApp" else "the Messages app"}. $only"
            }
            else -> {
                val pkg = target?.packageName?.takeIf { it.isNotEmpty() } ?: obs.packageName
                if (apps.allows(pkg)) null else "this screen is in ${obs.appLabel.ifBlank { pkg }}, which is not allowed: go back or open an allowed app. $only"
            }
        }
    }

    private fun ask(cmd: Command.Acting, target: Element?, obs: Observation): Verdict.Confirm? {
        val name = target?.label?.ifBlank { target.hint }?.take(40).orEmpty()

        if (cmd is Command.Call) return Verdict.Confirm(callQuestion(cmd), Risk.CALL)

        when (cmd) {
            is Command.Type -> {
                if (target?.password == true) return Verdict.Confirm("Type into the password field?", Risk.CREDENTIAL)
                if (cmd.text.contains('\n') || cmd.text.contains('\r')) {
                    return Verdict.Confirm("Type text with a line break${inField(name)}?", Risk.LINE_BREAK)
                }
            }
            is Command.Enter -> {
                val field = target ?: obs.focused
                val words = normalize(field?.gateText.orEmpty())
                if (!SEARCH_FIELD.containsMatchIn(words)) {
                    return Verdict.Confirm("Press the keyboard's action key${inField(name)}?", Risk.SUBMIT)
                }
            }
            is Command.Open -> {
                val scheme = SCHEME.find(cmd.target.trim())?.groupValues?.get(1)?.lowercase()
                if (scheme in ASK_SCHEMES) return Verdict.Confirm("Open ${cmd.target.take(60)}?", Risk.CALL)
            }
            else -> Unit
        }

        if (target != null && (cmd is Command.Tap || cmd is Command.LongPress || cmd is Command.DoubleTap)) {
            riskOf(target, obs)?.let { return Verdict.Confirm("${verb(cmd)} \"$name\"?", it) }
        }

        if (isMoneyApp(obs.packageName) && changes(cmd)) {
            val what = if (name.isNotEmpty()) "${verb(cmd)} \"$name\"" else verb(cmd)
            return Verdict.Confirm("$what in ${obs.appLabel.ifBlank { obs.packageName }}?", Risk.MONEY_APP)
        }
        return null
    }

    /** The risk named by a target's own words, or null. Backing-out controls never ask. */
    fun riskOf(target: Element, obs: Observation): Risk? {
        val words = normalize(target.gateText)
        if (words.isBlank() || BACK_OUT.matches(words)) return null
        val permissionContext = target.inDialog || obs.packageName in PERMISSION_PACKAGES
        if (permissionContext && PERMISSION_WORDS.containsMatchIn(words)) return Risk.PERMISSION
        for ((risk, rx) in RISK_WORDS) if (rx.containsMatchIn(words)) return risk
        return null
    }

    /** "Call Mummy Jio?", "Video call Papa on WhatsApp?" */
    fun callQuestion(cmd: Command.Call): String {
        val who = cmd.contact?.name ?: cmd.name
        return when {
            cmd.video -> "Video call $who on WhatsApp?"
            cmd.via == CallVia.WHATSAPP -> "Call $who on WhatsApp?"
            else -> "Call $who?"
        }
    }

    /** The question an ask shows for this command, e.g. Tap "Send"? */
    fun questionFor(cmd: Command.Acting, target: Element?): String {
        val name = target?.label?.ifBlank { target.hint }?.take(40).orEmpty()
        return if (name.isNotEmpty()) "${verb(cmd)} \"$name\"?" else "${verb(cmd)} here?"
    }

    fun isMoneyApp(pkg: String): Boolean {
        if (pkg in moneyPackages) return true
        val p = pkg.lowercase()
        return MONEY_HINTS.any { p.contains(it) }
    }

    private fun changes(cmd: Command.Acting): Boolean = when (cmd) {
        is Command.Tap, is Command.LongPress, is Command.DoubleTap,
        is Command.Type, is Command.Clear, is Command.Enter -> true
        else -> false
    }

    private fun pointOf(cmd: Command.Acting): Pair<Int, Int>? {
        val t = when (cmd) {
            is Command.Tap -> cmd.at
            is Command.LongPress -> cmd.at
            is Command.DoubleTap -> cmd.at
            is Command.Swipe -> return cmd.x1 to cmd.y1
            else -> return null
        }
        return (t as? Target.Point)?.let { it.x to it.y }
    }

    private fun verb(cmd: Command.Acting): String = when (cmd) {
        is Command.Tap -> "Tap"
        is Command.LongPress -> "Long-press"
        is Command.DoubleTap -> "Double-tap"
        is Command.Type -> "Type"
        is Command.Clear -> "Clear"
        is Command.Enter -> "Press Enter"
        else -> "Act"
    }

    private fun inField(name: String) = if (name.isNotEmpty()) " in \"$name\"" else ""

    companion object {
        const val BAN_PAY = "Glider never pays, buys, orders or moves money"
        const val BAN_DELETE = "Glider never deletes, erases or uninstalls anything"
        const val BAN_MONEY_APP = "Glider doesn't act inside payment or banking apps"
        const val BAN_SECRET_QUESTION = "Glider never asks for passwords, PINs, codes or card numbers"

        /** Questions that ask the user for a secret. */
        private val SECRET_QUESTION = words(
            "password", "passcode", "pin", "otp", "one time code", "one time password", "verification code",
            "security code", "2fa", "cvv", "cvc", "card number", "credit card", "debit card", "bank account",
            "account number", "routing number", "ssn", "social security", "aadhaar", "upi pin", "seed phrase",
            "recovery phrase", "private key",
        )

        val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.google.android.settings.intelligence",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
        )
        val PERMISSION_PACKAGES = setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
        )
        val DEFAULT_MONEY_PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user", // Google Pay (India)
            "com.google.android.apps.walletnfcrel", // Google Wallet
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp", // BHIM
            "in.amazon.mShop.android.shopping",
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.squareup.cash",
            "com.coinbase.android",
            "com.binance.dev",
            "com.zerodha.kite3",
            "com.nextbillion.groww",
            "com.wf.wellsfargomobile",
            "com.chase.sig.android",
        )
        private val MONEY_HINTS = listOf("bank", "upi", "wallet", "paytm", "phonepe", "pay.", ".pay", "payment")

        private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]{1,20}):""")
        private val OPEN_SCHEMES = setOf("http", "https", "mailto", "geo", "market")
        private val ASK_SCHEMES = setOf("tel", "sms", "smsto", "mms", "mmsto", "whatsapp")

        private val DANGER_SETTINGS = words(
            "accessibility", "developer options", "usb debugging", "wireless debugging", "install unknown apps",
            "unknown sources", "device admin", "device administrator", "factory reset", "erase all data",
            "reset phone", "reset options", "screen lock", "lock screen password", "change pin", "fingerprint",
            "face unlock", "find my device", "default apps", "special app access", "display over other apps",
        )
        private val SEARCH_FIELD = words("search", "url", "address", "query", "find", "go to", "location", "search bar")
        private val BACK_OUT = Regex(
            """^(?:cancel|close|dismiss|not now|no thanks|no|later|maybe later|back|navigate up|deny|don't allow|""" +
                """do not allow|skip|never|keep|undo|go back)$""",
        )
        private val PERMISSION_WORDS = words(
            "allow", "while using the app", "only this time", "grant", "accept", "agree", "i agree", "accept all",
            "continue", "turn on", "enable",
        )
        private val RISK_WORDS: List<Pair<Risk, Regex>> = listOf(
            Risk.PAY to words(
                "pay", "payment", "pay now", "buy", "buy now", "purchase", "checkout", "check out", "place order",
                "order now", "confirm order", "subscribe", "donate", "transfer", "send money", "top up", "recharge",
                "book now", "confirm booking", "proceed to pay", "upi",
                "pagar", "comprar", "payer", "acheter", "commander", "bezahlen", "kaufen", "bestellen",
                // Indian languages: Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Kannada,
                // Malayalam, Punjabi, Odia, Urdu. Phrases, so "Order history" and the like still run.
                "भुगतान", "खरीदें", "ऑर्डर करें", "ऑर्डर दें", "पे करें", "पेमेंट करें", "अभी खरीदें",
                "পেমেন্ট করুন", "অর্থপ্রদান", "কিনুন", "অর্ডার করুন",
                "पेमेंट करा", "खरेदी करा", "ऑर्डर करा",
                "చెల్లించు", "చెల్లించండి", "చెల్లింపు చేయండి", "కొనుగోలు చేయండి", "ఆర్డర్ చేయండి",
                "பணம் செலுத்து", "செலுத்தவும்", "இப்போது வாங்கு", "ஆர்டர் செய்",
                "ચુકવણી કરો", "ખરીદો", "ઓર્ડર કરો",
                "ಪಾವತಿಸಿ", "ಖರೀದಿಸಿ", "ಆರ್ಡರ್ ಮಾಡಿ",
                "പണമടയ്ക്കുക", "ഇപ്പോൾ വാങ്ങുക", "ഓർഡർ ചെയ്യുക",
                "ਭੁਗਤਾਨ ਕਰੋ", "ਖਰੀਦੋ", "ਆਰਡਰ ਕਰੋ",
                "ପେମେଣ୍ଟ କରନ୍ତୁ", "କିଣନ୍ତୁ",
                "ادائیگی کریں", "خریدیں", "آرڈر کریں",
            ),
            Risk.DELETE to words(
                "delete", "remove", "trash", "erase", "uninstall", "discard", "clear data", "clear all",
                "clear history", "clear storage", "clear chat", "wipe", "empty trash", "delete for everyone",
                "delete account", "deactivate", "close account", "factory reset", "erase all", "format",
                "eliminar", "borrar", "excluir", "supprimer", "effacer", "löschen", "entfernen",
                "हटाएं", "हटाएँ", "मिटाएं", "डिलीट",
                "মুছুন", "মুছে ফেলুন", "ডিলিট",
                "हटवा", "मिटवा", "काढून टाका",
                "తొలగించు", "తొలగించండి", "డిలీట్",
                "நீக்கு", "அழிக்கவும்", "டெலிட்",
                "કાઢી નાખો", "ડિલીટ",
                "ಅಳಿಸಿ", "ಅಳಿಸು", "ಡಿಲೀಟ್",
                "ഇല്ലാതാക്കുക", "മായ്ക്കുക", "ഡിലീറ്റ്",
                "ਮਿਟਾਓ", "ਹਟਾਓ", "ਡਿਲੀਟ",
                "ବିଲୋପ କରନ୍ତୁ", "ଡିଲିଟ୍",
                "حذف کریں", "مٹائیں", "ڈیلیٹ",
            ),
            Risk.SEND to words(
                "send", "post", "publish", "tweet", "retweet", "repost", "submit", "upload", "send message",
                "enviar", "publicar", "envoyer", "publier", "senden", "absenden", "veröffentlichen",
                "भेजें", "भेजो", "पोस्ट",
                "পাঠান", "পাঠাও", "প্রেরণ করুন",
                "पाठवा",
                "పంపు", "పంపండి",
                "அனுப்பு", "அனுப்பவும்",
                "મોકલો",
                "ಕಳುಹಿಸಿ", "ಕಳುಹಿಸು",
                "അയയ്ക്കുക", "അയക്കുക",
                "ਭੇਜੋ",
                "ପଠାନ୍ତୁ",
                "بھیجیں", "ارسال کریں",
            ),
            Risk.ACCOUNT to words("sign out", "log out", "logout", "change password", "reset password"),
            Risk.CALL to words(
                "call", "voice call", "video call", "dial", "llamar", "ligar", "appeler", "anrufen", "कॉल",
                "কল করুন", "ভিডিও কল", "ভয়েস কল",
                "कॉल करा", "फोन करा",
                "కాల్ చేయి", "కాల్ చేయండి", "వీడియో కాల్", "వాయిస్ కాల్",
                "அழைக்கவும்", "வீடியோ அழைப்பு", "குரல் அழைப்பு",
                "કૉલ કરો", "કોલ કરો", "વિડિઓ કૉલ",
                "ಕರೆ ಮಾಡಿ", "ವೀಡಿಯೊ ಕರೆ",
                "വിളിക്കുക", "വീഡിയോ കോൾ",
                "ਕਾਲ ਕਰੋ", "ਵੀਡੀਓ ਕਾਲ",
                "କଲ୍ କରନ୍ତୁ",
                "کال کریں", "ویڈیو کال",
            ),
            Risk.INSTALL to words("install", "update"),
            Risk.SOCIAL to words("block", "report", "unfriend", "unfollow", "leave group", "exit group", "leave"),
        )

        /** Lowercase, camelCase split, punctuation to spaces. */
        fun normalize(text: String): String =
            // Zero-width joiners shape Indic text; dropping them keeps words like "അയയ്‌ക്കുക" whole.
            text.replace("\u200C", "").replace("\u200D", "")
                .replace(Regex("([a-z])([A-Z])"), "$1 $2")
                .lowercase()
                .replace(Regex("[^\\p{L}\\p{M}\\p{N}']+"), " ")
                .trim()

        private fun contains(words: String, phrase: String): Boolean = words(phrase).containsMatchIn(words)

        /** One regex matching any phrase as whole words (for scripts without spaces between marks, a substring). */
        private fun words(vararg phrases: String): Regex {
            val alts = phrases.joinToString("|") { p ->
                val e = Regex.escape(p)
                if (p.all { it.code < 0x0900 }) """(?<![\p{L}\p{N}])$e(?![\p{L}\p{N}])""" else e
            }
            return Regex(alts)
        }
    }
}
