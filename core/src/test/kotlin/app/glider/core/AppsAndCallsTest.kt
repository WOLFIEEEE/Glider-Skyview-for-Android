package app.glider.core

import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.agent.InstantCommands
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.agent.Prompt
import app.glider.core.agent.PromptStyle
import app.glider.core.commands.CallVia
import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.Contact
import app.glider.core.commands.GlobalAction
import app.glider.core.commands.Target
import app.glider.core.llm.ScriptedProvider
import app.glider.core.safety.AppAccess
import app.glider.core.safety.Risk
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.TaskScope
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Allowed apps, and calls and messages to people from the contacts. */
class AppsAndCallsTest {
    private val only = AppAccess(
        packages = setOf("com.google.android.youtube", "com.whatsapp", "com.google.android.dialer"),
        names = listOf("YouTube", "WhatsApp", "Phone"),
        phone = true,
        whatsapp = true,
    )

    private fun screen(pkg: String, label: String) = Observation(
        null, 720, 1600,
        listOf(Element(1, "button", "Play", Rect(0, 0, 200, 100), clickable = true, packageName = pkg)),
        pkg, label,
    )

    private fun cmd(line: String) = (CommandParser.parse(line) as CommandParser.Result.Ok).command as Command.Acting

    @Test
    fun limitedAppsRefuseEverythingElse() {
        val gate = SafetyGate("app.glider.agent", apps = only)
        val chrome = screen("com.android.chrome", "Chrome")
        val youtube = screen("com.google.android.youtube", "YouTube")
        assertEquals(Verdict.Allow, gate.check(cmd("tap #1"), youtube.element(1), youtube))
        val outside = assertIs<Verdict.Deny>(gate.check(cmd("tap #1"), chrome.element(1), chrome))
        assertTrue("Chrome, which is not allowed" in outside.reason && "YouTube, WhatsApp and Phone" in outside.reason, outside.reason)
        assertIs<Verdict.Deny>(gate.check(cmd("type \"hello\""), null, chrome))
        assertIs<Verdict.Deny>(gate.check(cmd("open \"Chrome\""), null, youtube))
        assertIs<Verdict.Deny>(gate.check(cmd("open \"https://example.com\""), null, youtube))
        assertIs<Verdict.Deny>(gate.check(cmd("notifications"), null, youtube))
        assertEquals(Verdict.Allow, gate.check(cmd("open \"YouTube\""), null, chrome))
        assertEquals(Verdict.Allow, gate.check(cmd("open \"whatsapp\""), null, chrome))
        // Leaving a screen is always fine.
        assertEquals(Verdict.Allow, gate.check(Command.Global(GlobalAction.BACK, "back"), null, chrome))
        assertEquals(Verdict.Allow, gate.check(Command.Global(GlobalAction.HOME, "home"), null, chrome))
        // Android's permission dialog over an allowed app still asks, as it always does.
        val dialog = Element(1, "button", "Allow", Rect(0, 0, 200, 100), clickable = true, packageName = "com.android.permissioncontroller", inDialog = true)
        val perm = Observation(null, 720, 1600, listOf(dialog), "com.android.permissioncontroller", "Permissions")
        assertEquals(Risk.PERMISSION, assertIs<Verdict.Confirm>(gate.check(cmd("tap #1"), dialog, perm)).risk)
    }

    @Test
    fun allAppsIsTheDefaultAndChangesNothing() {
        val gate = SafetyGate("app.glider.agent")
        val chrome = screen("com.android.chrome", "Chrome")
        assertEquals(Verdict.Allow, gate.check(cmd("tap #1"), chrome.element(1), chrome))
        assertEquals(Verdict.Allow, gate.check(cmd("open \"Chrome\""), null, chrome))
    }

    @Test
    fun limitedAppsStillKeepEveryBan() {
        val gate = SafetyGate("app.glider.agent", apps = only.copy(packages = only.packages!! + "com.phonepe.app"))
        val pay = Element(1, "button", "Pay now", Rect(0, 0, 200, 100), clickable = true, packageName = "com.whatsapp")
        val chat = Observation(null, 720, 1600, listOf(pay), "com.whatsapp", "WhatsApp")
        assertIs<Verdict.Deny>(gate.check(cmd("tap #1"), pay, chat))
    }

    @Test
    fun callsNeedTheirAppAllowedAndAlwaysAskByDefault() {
        val gate = SafetyGate("app.glider.agent", apps = only.copy(phone = false))
        val home = screen("com.google.android.apps.nexuslauncher", "Home")
        val mummy = Contact("1", "Mummy")
        val phoneCall = Command.Call("Mummy", false, CallVia.PHONE, "call \"Mummy\"", mummy)
        assertTrue("calling needs the Phone app" in assertIs<Verdict.Deny>(gate.check(phoneCall, null, home)).reason)
        val video = Command.Call("Mummy", true, CallVia.WHATSAPP, "video call \"Mummy\"", mummy)
        val ask = assertIs<Verdict.Confirm>(gate.check(video, null, home))
        assertEquals("Video call Mummy on WhatsApp?" to Risk.CALL, ask.question to ask.risk)
        // The call ask lifts only when it is off and the user's own words asked for a call.
        gate.askBeforeCalls = false
        assertEquals(Verdict.Allow, gate.check(video, null, home, TaskScope.of("video call mummy")))
        assertIs<Verdict.Confirm>(gate.check(video, null, home, TaskScope.of("open youtube")))
    }

    private class People(private val contacts: List<Contact>?, var approve: Boolean = true) : Device {
        val executed = mutableListOf<Command.Acting>()
        val asked = mutableListOf<String>()
        override suspend fun observe() = Observation(null, 720, 1600, emptyList(), "com.google.android.apps.nexuslauncher", "Home")
        override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
            executed += cmd
            return ExecResult.OK
        }
        override suspend fun confirm(ask: Verdict.Confirm): Boolean {
            asked += ask.question
            return approve
        }
        override suspend fun say(text: String) {}
        override suspend fun settle(maxMs: Long) = true
        override suspend fun contacts() = contacts
    }

    private val book = listOf(Contact("1", "Mummy Jio"), Contact("2", "Mummy Office"), Contact("3", "Papa Ji"), Contact("4", "Rahul Sharma", listOf("beta")))
    private val fast = PlannerConfig(settleMs = 0)

    @Test
    fun anInstantCallFindsThePersonAndAsksFirst() = runTest {
        val device = People(book)
        val provider = ScriptedProvider(emptyList(), chunkDelayMs = 0)
        val outcome = Planner(provider, device, SafetyGate("app.glider.agent"), fast).run("papa ko call karo")
        assertIs<Outcome.Done>(outcome)
        val call = assertIs<Command.Call>(device.executed.single())
        assertEquals("Papa Ji" to CallVia.PHONE, call.contact?.name to call.via)
        assertEquals(listOf("Call Papa Ji?"), device.asked)
        assertTrue(provider.requests.isEmpty(), "no model needed")
    }

    @Test
    fun theUsersPreferredAppIsUsed() = runTest {
        val device = People(book)
        val config = fast.copy(callVia = CallVia.WHATSAPP)
        Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), device, SafetyGate("app.glider.agent"), config).run("call beta")
        val call = assertIs<Command.Call>(device.executed.single())
        assertEquals("Rahul Sharma" to CallVia.WHATSAPP, call.contact?.name to call.via)
        assertEquals(listOf("Call Rahul Sharma on WhatsApp?"), device.asked)
    }

    @Test
    fun severalMatchesGoToTheModelToAskWhichOne() = runTest {
        val device = People(book)
        val provider = ScriptedProvider(listOf("ask \"Mummy Jio or Mummy Office?\"", "call \"Mummy Office\"\ndone \"Calling Mummy Office.\""), chunkDelayMs = 0)
        val answering = object : Device by device {
            override suspend fun ask(question: String) = "office wali"
        }
        val outcome = Planner(provider, answering, SafetyGate("app.glider.agent"), fast).run("call mummy")
        assertIs<Outcome.Done>(outcome)
        assertTrue("\"Mummy Jio\", \"Mummy Office\" all fit" in provider.requests[0].text, provider.requests[0].text)
        assertEquals("Mummy Office", assertIs<Command.Call>(device.executed.single()).contact?.name)
    }

    @Test
    fun noMatchAndNoPermissionNeverCall() = runTest {
        val none = People(book)
        val stopped = Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), none, SafetyGate("app.glider.agent"), fast).run("call Kavita")
        assertEquals("No contact is named \"Kavita\".", assertIs<Outcome.Stopped>(stopped).message)
        assertTrue(none.executed.isEmpty())
        val locked = People(null)
        val noPermission = Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), locked, SafetyGate("app.glider.agent"), fast).run("call papa")
        assertTrue(assertIs<Outcome.Stopped>(noPermission).message.startsWith("Glider may not read your contacts yet"))
        assertTrue(locked.executed.isEmpty())
    }

    @Test
    fun aDeclinedCallStops() = runTest {
        val device = People(book, approve = false)
        val outcome = Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), device, SafetyGate("app.glider.agent"), fast).run("call papa")
        assertIs<Outcome.Stopped>(outcome)
        assertTrue(device.executed.isEmpty())
    }

    @Test
    fun callPhrasesInEnglishAndHindi() {
        fun m(t: String) = InstantCommands.match(t)
        assertEquals(listOf("call \"Mummy\""), m("call Mummy"))
        assertEquals(listOf("video call \"papa\""), m("video call papa"))
        assertEquals(listOf("call \"papa\" whatsapp"), m("call papa on whatsapp"))
        assertEquals(listOf("call \"mummy\""), m("mummy ko call karo"))
        assertEquals(listOf("video call \"Rahul\""), m("Rahul ko video call karo"))
        assertEquals(listOf("call \"पापा\""), m("पापा को फ़ोन लगाओ"))
        assertEquals(listOf("video call \"दीदी\""), m("दीदी को वीडियो कॉल करो"))
        assertNull(m("call mummy and tell her I'm late"))
        assertNull(m("mummy ko call karke bolo main late hoon"))
    }

    @Test
    fun theModelHearsTheAllowedAppsAndCallPreference() = runTest {
        val gate = SafetyGate("app.glider.agent", apps = only)
        for (style in PromptStyle.entries) {
            val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
            Planner(provider, People(book), gate, fast.copy(promptStyle = style, callVia = CallVia.WHATSAPP)).run("play some music")
            val text = provider.requests.first().text
            assertTrue("Apps you may use: YouTube, WhatsApp and Phone. Never open or use any other app" in text, text)
            assertTrue("Calls go through WhatsApp; video calls through WhatsApp." in text, text)
        }
        assertTrue("call \"Name\"" in Prompt.SYSTEM && "call \"Name\"" in Prompt.SYSTEM_COMPACT)
    }
}
