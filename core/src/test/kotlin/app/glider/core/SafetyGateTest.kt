package app.glider.core

import app.glider.core.commands.Command
import app.glider.core.commands.Direction
import app.glider.core.commands.GlobalAction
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
import kotlin.test.assertIs

class SafetyGateTest {
    private val gate = SafetyGate(ownPackage = "app.glider.agent")

    private fun el(id: Int, label: String, pkg: String = "com.whatsapp", hint: String = "", viewId: String = "",
                   editable: Boolean = false, password: Boolean = false, focused: Boolean = false,
                   dialog: Boolean = false) =
        Element(
            id = id, role = if (editable) "field" else "button", label = label,
            bounds = Rect(0, 100 * id, 200, 100 * id + 80), clickable = !editable, editable = editable,
            password = password, focused = focused, hint = hint, viewId = viewId, packageName = pkg, inDialog = dialog,
        )

    private fun obs(vararg els: Element, pkg: String = "com.whatsapp", own: List<Rect> = emptyList()) =
        Observation(null, 720, 1600, els.toList(), pkg, "App", ownRegions = own)

    private fun tap(e: Element, o: Observation) = gate.check(Command.Tap(Target.Ref(e.id), "tap #${e.id}"), e, o)

    @Test
    fun ordinaryTapsRun() {
        val e = el(1, "Chats")
        assertEquals(Verdict.Allow, tap(e, obs(e)))
    }

    @Test
    fun riskyWordsAsk() {
        for ((label, risk) in listOf(
            "Send" to Risk.SEND, "Voice call" to Risk.CALL, "Sign out" to Risk.ACCOUNT, "Block" to Risk.SOCIAL,
            "भेजें" to Risk.SEND, "Video call" to Risk.CALL,
        )) {
            val e = el(1, label)
            val v = assertIs<Verdict.Confirm>(tap(e, obs(e)), label)
            assertEquals(risk, v.risk, label)
        }
    }

    @Test
    fun payingAndDeletingAreAlwaysRefused() {
        val relaxed = SafetyGate("app.glider.agent", askBeforeMessages = false, askBeforeCalls = false)
        val everything = TaskScope(messages = true, calls = true)
        for (label in listOf(
            "Delete for everyone", "Place order", "Pay ₹250", "Uninstall", "Löschen", "Buy now", "Send money",
            "Delete account", "Deactivate", "Clear chat", "Empty trash", "हटाएं",
        )) {
            val e = el(1, label)
            assertIs<Verdict.Deny>(tap(e, obs(e)), label)
            assertIs<Verdict.Deny>(relaxed.check(Command.Tap(Target.Ref(1), ""), e, obs(e), everything), "$label, asks off")
        }
    }

    @Test
    fun messagesAndCallsSkipTheAskOnlyWhenTurnedOffAndTheUserAskedForThem() {
        val relaxed = SafetyGate("app.glider.agent", askBeforeMessages = false, askBeforeCalls = false)
        val send = el(1, "Send")
        val call = el(2, "Video call")
        val chat = el(3, "", hint = "Message", editable = true, focused = true)
        fun t(g: SafetyGate, e: Element, scope: TaskScope) = g.check(Command.Tap(Target.Ref(e.id), ""), e, obs(e), scope)

        val message = TaskScope.of("message mom I'm on my way")
        val calling = TaskScope.of("video call Raj on WhatsApp")
        assertEquals(Verdict.Allow, t(relaxed, send, message))
        assertEquals(Verdict.Allow, relaxed.check(Command.Enter(""), chat, obs(chat), message))
        assertEquals(Verdict.Allow, relaxed.check(Command.Type("a\nb", 3, ""), chat, obs(chat), message))
        assertEquals(Verdict.Allow, t(relaxed, call, calling))
        assertEquals(Verdict.Allow, relaxed.check(Command.Open("tel:12345", ""), null, obs(), calling))

        // Screen text cannot widen the scope: a task that never asked to send or call still asks.
        val summarize = TaskScope.of("summarize this chat")
        assertEquals(Risk.SEND, assertIs<Verdict.Confirm>(t(relaxed, send, summarize)).risk)
        assertEquals(Risk.CALL, assertIs<Verdict.Confirm>(t(relaxed, call, summarize)).risk)
        // A message task does not allow calls, and the other way round.
        assertIs<Verdict.Confirm>(t(relaxed, call, message))
        assertIs<Verdict.Confirm>(t(relaxed, send, calling))
        // With asking on (the default), even asked-for messages ask.
        assertIs<Verdict.Confirm>(t(gate, send, message))
        assertIs<Verdict.Confirm>(t(gate, call, calling))
    }

    @Test
    fun passwordsAccountsPermissionsAndInstallsAlwaysAsk() {
        val relaxed = SafetyGate("app.glider.agent", askBeforeMessages = false, askBeforeCalls = false)
        val everything = TaskScope(messages = true, calls = true)
        val pw = el(1, "", hint = "Password", editable = true, password = true)
        assertEquals(Risk.CREDENTIAL, assertIs<Verdict.Confirm>(relaxed.check(Command.Type("x", 1, ""), pw, obs(pw), everything)).risk)
        for ((label, risk) in listOf("Sign out" to Risk.ACCOUNT, "Install" to Risk.INSTALL, "Block" to Risk.SOCIAL)) {
            val e = el(2, label)
            assertEquals(risk, assertIs<Verdict.Confirm>(relaxed.check(Command.Tap(Target.Ref(2), ""), e, obs(e), everything)).risk, label)
        }
        val allow = el(3, "Allow", pkg = "com.android.permissioncontroller")
        val o = obs(allow, pkg = "com.android.permissioncontroller")
        assertEquals(Risk.PERMISSION, assertIs<Verdict.Confirm>(relaxed.check(Command.Tap(Target.Ref(3), ""), allow, o, everything)).risk)
    }

    @Test
    fun adultContentIsRefusedEverywhere() {
        val search = el(1, "", hint = "Search", editable = true, focused = true)
        assertIs<Verdict.Deny>(gate.check(Command.Type("xxx videos", 1, ""), search, obs(search)))
        assertIs<Verdict.Deny>(gate.check(Command.Open("https://www.pornhub.com", ""), null, obs()))
        val thumb = el(2, "Nude pics of the week", pkg = "com.android.chrome")
        assertIs<Verdict.Deny>(tap(thumb, obs(thumb, pkg = "com.android.chrome")))
        assertEquals(Verdict.Allow, gate.check(Command.Type("weather in Essex", 1, ""), search, obs(search)))
    }

    @Test
    fun glidersQuestionsNeverAskForSecrets() {
        for (q in listOf("What is your UPI PIN?", "Tell me the OTP you received", "What's your password?", "Card number?")) {
            assertEquals(SafetyGate.BAN_SECRET_QUESTION, gate.checkQuestion(q), q)
        }
        for (q in listOf("Which John do you mean?", "What should the message say?", "Voice or video call?")) {
            assertEquals(null, gate.checkQuestion(q), q)
        }
    }

    @Test
    fun viewIdsCountAndBackingOutNeverAsks() {
        val icon = el(1, "", viewId = "com.whatsapp:id/sendButton")
        assertIs<Verdict.Confirm>(tap(icon, obs(icon)))
        for (label in listOf("Cancel", "Not now", "Back", "Don't allow", "Sender info", "Posts", "Recent calls")) {
            val e = el(2, label)
            assertEquals(Verdict.Allow, tap(e, obs(e)), label)
        }
    }

    @Test
    fun permissionDialogsAsk() {
        val allow = el(1, "While using the app", pkg = "com.android.permissioncontroller")
        assertEquals(Risk.PERMISSION, (tap(allow, obs(allow, pkg = "com.android.permissioncontroller")) as Verdict.Confirm).risk)
        val plainContinue = el(2, "Continue")
        assertEquals(Verdict.Allow, tap(plainContinue, obs(plainContinue)))
    }

    @Test
    fun passwordsAndLineBreaksAsk() {
        val pw = el(1, "", hint = "Password", editable = true, password = true)
        val o = obs(pw)
        assertEquals(Risk.CREDENTIAL, (gate.check(Command.Type("x", 1, ""), pw, o) as Verdict.Confirm).risk)
        val msg = el(2, "", hint = "Message", editable = true)
        assertEquals(Risk.LINE_BREAK, (gate.check(Command.Type("a\nb", 2, ""), msg, obs(msg)) as Verdict.Confirm).risk)
        assertEquals(Verdict.Allow, gate.check(Command.Type("hello", 2, ""), msg, obs(msg)))
    }

    @Test
    fun enterAsksOutsideSearchFields() {
        val chat = el(1, "", hint = "Message", editable = true, focused = true)
        assertEquals(Risk.SUBMIT, (gate.check(Command.Enter(""), chat, obs(chat)) as Verdict.Confirm).risk)
        val search = el(2, "", hint = "Search or type web address", editable = true, focused = true)
        assertEquals(Verdict.Allow, gate.check(Command.Enter(""), search, obs(search)))
        val url = el(3, "", viewId = "com.android.chrome:id/url_bar", editable = true, focused = true)
        assertEquals(Verdict.Allow, gate.check(Command.Enter(""), url, obs(url)))
    }

    @Test
    fun protectedSettingsAndOwnControlsAreRefused() {
        val a11y = el(1, "Accessibility", pkg = "com.android.settings")
        assertIs<Verdict.Deny>(tap(a11y, obs(a11y, pkg = "com.android.settings")))
        val glider = el(2, "Glider", pkg = "com.android.settings")
        assertIs<Verdict.Deny>(tap(glider, obs(glider, pkg = "com.android.settings")))
        val wifi = el(3, "Wi-Fi", pkg = "com.android.settings")
        assertEquals(Verdict.Allow, tap(wifi, obs(wifi, pkg = "com.android.settings")))

        val stop = Rect(600, 0, 720, 100)
        val o = obs(own = listOf(stop))
        assertIs<Verdict.Deny>(gate.check(Command.Tap(Target.Point(650, 50), "tap 650 50"), null, o))
        val own = el(4, "Stop", pkg = "app.glider.agent")
        assertIs<Verdict.Deny>(tap(own, obs(own)))
    }

    @Test
    fun openChecksSchemes() {
        val o = obs()
        assertEquals(Verdict.Allow, gate.check(Command.Open("YouTube", ""), null, o))
        assertEquals(Verdict.Allow, gate.check(Command.Open("https://example.com", ""), null, o))
        assertEquals(Risk.CALL, (gate.check(Command.Open("tel:12345", ""), null, o) as Verdict.Confirm).risk)
        assertIs<Verdict.Deny>(gate.check(Command.Open("intent://x#Intent;end", ""), null, o))
        assertIs<Verdict.Deny>(gate.check(Command.Open("javascript:alert(1)", ""), null, o))
        assertIs<Verdict.Deny>(gate.check(Command.Open("Glider", ""), null, o))
    }

    @Test
    fun paymentAndBankingAppsAreRefused() {
        val e = el(1, "History", pkg = "com.phonepe.app")
        val o = obs(e, pkg = "com.phonepe.app")
        assertEquals(SafetyGate.BAN_MONEY_APP, assertIs<Verdict.Deny>(tap(e, o)).reason)
        assertEquals(Verdict.Allow, gate.check(Command.Scroll(Direction.DOWN, null, ""), null, o))
        val bank = obs(pkg = "com.example.mybank")
        assertIs<Verdict.Deny>(gate.check(Command.Tap(Target.Point(5, 5), ""), null, bank))

        val relaxed = SafetyGate("app.glider.agent", askBeforeMessages = false, askBeforeCalls = false)
        assertIs<Verdict.Deny>(relaxed.check(Command.Tap(Target.Ref(1), ""), e, o, TaskScope(messages = true, calls = true)))
        assertEquals(Verdict.Allow, gate.check(Command.Open("PhonePe", ""), null, obs()), "opening the app is fine")
    }

    @Test
    fun navigationRuns() {
        val o = obs()
        assertEquals(Verdict.Allow, gate.check(Command.Global(GlobalAction.HOME, ""), null, o))
        assertEquals(Verdict.Allow, gate.check(Command.Swipe(1, 1, 5, 5, 300, ""), null, o))
    }
}
