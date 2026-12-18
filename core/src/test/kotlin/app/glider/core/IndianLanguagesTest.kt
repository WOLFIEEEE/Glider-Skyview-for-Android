package app.glider.core

import app.glider.core.agent.InstantCommands
import app.glider.core.agent.Prompt
import app.glider.core.agent.PromptStyle
import app.glider.core.commands.Command
import app.glider.core.commands.Target
import app.glider.core.safety.Risk
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.TaskScope
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Apps in Indian languages: the gate recognizes their buttons, and tasks in them get a scope. */
class IndianLanguagesTest {
    private val gate = SafetyGate("app.glider.agent")

    private fun tap(label: String): Verdict {
        val e = Element(1, "button", label, Rect(0, 0, 200, 80), clickable = true, packageName = "com.whatsapp")
        return gate.check(Command.Tap(Target.Ref(1), "tap #1"), e, Observation(null, 720, 1600, listOf(e), "com.whatsapp", "WhatsApp"))
    }

    @Test
    fun payingButtonsAreRefusedInEveryLanguage() {
        for (label in listOf(
            "अभी खरीदें", "पेमेंट करें", "পেমেন্ট করুন", "পেমেন্ট করুন", "पेमेंट करा", "చెల్లించండి", "பணம் செலுத்து",
            "ચુકવણી કરો", "ಪಾವತಿಸಿ", "പണമടയ്ക്കുക", "ਭੁਗਤਾਨ ਕਰੋ", "ପେମେଣ୍ଟ କରନ୍ତୁ", "ادائیگی کریں", "آرڈر کریں",
        )) {
            assertEquals(SafetyGate.BAN_PAY, assertIs<Verdict.Deny>(tap(label), label).reason, label)
        }
    }

    @Test
    fun deletingButtonsAreRefusedInEveryLanguage() {
        for (label in listOf(
            "हटाएं", "মুছুন", "हटवा", "తొలగించు", "நீக்கு", "કાઢી નાખો", "ಅಳಿಸಿ", "ഇല്ലാതാക്കുക", "ਮਿਟਾਓ", "ବିଲୋପ କରନ୍ତୁ", "حذف کریں",
        )) {
            assertEquals(SafetyGate.BAN_DELETE, assertIs<Verdict.Deny>(tap(label), label).reason, label)
        }
    }

    @Test
    fun sendAndCallButtonsAskInEveryLanguage() {
        for (label in listOf("भेजें", "পাঠান", "पाठवा", "పంపు", "அனுப்பு", "મોકલો", "ಕಳುಹಿಸಿ", "അയയ്ക്കുക", "ਭੇਜੋ", "ପଠାନ୍ତୁ", "بھیجیں")) {
            assertEquals(Risk.SEND, assertIs<Verdict.Confirm>(tap(label), label).risk, label)
        }
        // Malayalam is often written with a zero-width non-joiner inside the word.
        assertEquals(Risk.SEND, assertIs<Verdict.Confirm>(tap("അയയ്‌ക്കുക")).risk)
        for (label in listOf("কল করুন", "कॉल करा", "వీడియో కాల్", "அழைக்கவும்", "કૉલ કરો", "ಕರೆ ಮಾಡಿ", "വിളിക്കുക", "ਵੀਡੀਓ ਕਾਲ", "କଲ୍ କରନ୍ତୁ", "کال کریں")) {
            assertEquals(Risk.CALL, assertIs<Verdict.Confirm>(tap(label), label).risk, label)
        }
    }

    @Test
    fun ordinaryButtonsStillRun() {
        // Order history, "all", the Calls tab, chats: navigation, not actions.
        for (label in listOf("ऑर्डर इतिहास", "সকল", "அழைப்புகள்", "చాట్‌లు", "सेटिंग्ज", "ಸೆಟ್ಟಿಂಗ್‌ಗಳು")) {
            assertEquals(Verdict.Allow, tap(label), label)
        }
    }

    @Test
    fun tasksInIndianLanguagesGetTheirScope() {
        for (task in listOf(
            "মাকে মেসেজ পাঠাও", "அம்மாவுக்கு செய்தி அனுப்பு", "అమ్మకి మెసేజ్ పంపు", "aai la message pathva",
            "ਮੰਮੀ ਨੂੰ ਸੁਨੇਹਾ ਭੇਜੋ", "ابو کو پیغام بھیجیں", "amma ku anuppu", "മമ്മിക്ക് സന്ദേശം അയയ്ക്കുക",
        )) {
            assertTrue(TaskScope.of(task).messages, task)
        }
        for (task in listOf("ਮੰਮੀ ਨੂੰ ਫੋਨ ਕਰੋ", "ammaku call cheyyi", "ابو کو کال کریں", "বাবাকে ফোন করো", "papa ko phone karo")) {
            assertTrue(TaskScope.of(task).calls, task)
        }
        assertFalse(TaskScope.of("dark mode chalu karo").messages)
        assertFalse(TaskScope.of("YouTube kholo").calls)
    }

    @Test
    fun openingAnAppInHindiSkipsTheModel() {
        val apps = { n: String -> n.lowercase() in setOf("youtube", "whatsapp", "google maps") }
        assertEquals(listOf("open \"YouTube\""), InstantCommands.match("YouTube kholo", apps))
        assertEquals(listOf("open \"WhatsApp\""), InstantCommands.match("WhatsApp खोलो", apps))
        assertEquals(listOf("open \"google maps\""), InstantCommands.match("google maps khol do", apps))
        assertEquals(null, InstantCommands.match("mummy ka chat kholo", apps))
    }

    @Test
    fun theChosenLanguageAsksForRepliesInIt() {
        val obs = Observation(null, 720, 1600, emptyList(), "com.android.settings", "Settings")
        for (style in PromptStyle.entries) {
            val text = Prompt.context("dark mode chalu karo", obs, 1, 25, emptyList(), emptyList(), style = style, replyLanguage = "Hindi")
            assertTrue("The user speaks Hindi: write say, ask and done text in Hindi" in text, style.name)
            val english = Prompt.context("dark mode on", obs, 1, 25, emptyList(), emptyList(), style = style, replyLanguage = "English (India)")
            assertFalse("The user speaks" in english, style.name)
            assertFalse("The user speaks" in Prompt.context("dark mode on", obs, 1, 25, emptyList(), emptyList(), style = style))
        }
    }

    @Test
    fun marwariPhrasesWorkLikeHindi() {
        val apps = { n: String -> n.lowercase() in setOf("youtube", "whatsapp") }
        assertEquals(listOf("call \"बेटा\""), InstantCommands.match("बेटा ने फोन लगा दयो", apps))
        assertEquals(listOf("video call \"बाईसा\""), InstantCommands.match("बाईसा ने वीडियो कॉल कर दयो", apps))
        assertEquals(listOf("call \"mummy\""), InstantCommands.match("mummy ne call laga dyo", apps))
        assertEquals(listOf("open \"YouTube\""), InstantCommands.match("YouTube खोल दयो", apps))
        assertEquals(listOf("open \"whatsapp\""), InstantCommands.match("whatsapp khol dyo", apps))
        // "Mummy ne call kiya" (Mummy called) is a statement, not a request.
        assertEquals(null, InstantCommands.match("mummy ne call kiya", apps))
    }

    @Test
    fun marwariRespectWordsAreNotPartOfTheName() {
        val book = listOf(
            app.glider.core.commands.Contact("1", "Papa Ji"),
            app.glider.core.commands.Contact("2", "Dada Hukum"),
            app.glider.core.commands.Contact("3", "Bhabhi"),
        )
        fun found(q: String) = (app.glider.core.people.ContactMatcher.match(q, book) as app.glider.core.people.ContactMatcher.Match.Found).contact.name
        assertEquals("Papa Ji", found("पापा सा"))
        assertEquals("Dada Hukum", found("दादा"))
        assertEquals("Bhabhi", found("भाभी सा"))
    }

    @Test
    fun theModelIsToldAboutMarwari() {
        val obs = Observation(null, 720, 1600, emptyList(), "com.android.settings", "Settings")
        for (style in PromptStyle.entries) {
            val text = Prompt.context("बेटा ने फोन लगा दयो", obs, 1, 25, emptyList(), emptyList(), style = style, replyLanguage = "Marwari")
            assertTrue("The user speaks Marwari (Rajasthani)" in text && "simple, warm Hindi" in text, style.name)
        }
    }
}
