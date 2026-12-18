package app.glider.core

import app.glider.core.agent.AgentEvent
import app.glider.core.agent.ChatJudge
import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.agent.InstantCommands
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.commands.Command
import app.glider.core.llm.LlmException
import app.glider.core.llm.LlmProvider
import app.glider.core.llm.LlmRequest
import app.glider.core.llm.ScriptedProvider
import app.glider.core.safety.ContentFilter
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class FakeDevice(
    var screen: Observation,
    var approve: Boolean = true,
) : Device {
    val executed = mutableListOf<String>()
    val asked = mutableListOf<String>()
    val said = mutableListOf<String>()
    var takeoverReason: String? = null
    var failNext: String? = null

    override suspend fun observe() = screen
    override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
        executed += cmd.source
        failNext?.let { failNext = null; return ExecResult.fail(it) }
        return ExecResult.OK
    }
    override suspend fun confirm(ask: Verdict.Confirm): Boolean {
        asked += ask.question
        return approve
    }
    override suspend fun say(text: String) { said += text }

    /** Answers to Glider's questions, in order; null means the user did not answer. */
    val answers = ArrayDeque<String?>()
    val questions = mutableListOf<String>()
    override suspend fun ask(question: String): String? {
        questions += question
        return answers.removeFirstOrNull()
    }
    var changes = true
    override suspend fun settle(maxMs: Long) = changes
    override fun takeover() = takeoverReason
    override fun isAppName(name: String) = name.lowercase() in setOf("youtube", "google maps")
}

class PlannerTest {
    private val gate = SafetyGate("app.glider.agent")
    private val chat = Observation(
        jpeg = byteArrayOf(1, 2, 3), width = 720, height = 1600, packageName = "com.whatsapp", appLabel = "WhatsApp",
        elements = listOf(
            Element(1, "field", "", Rect(20, 1480, 600, 1560), editable = true, hint = "Message", packageName = "com.whatsapp"),
            Element(2, "button", "Send", Rect(620, 1480, 700, 1560), clickable = true, packageName = "com.whatsapp"),
            Element(3, "button", "Mom", Rect(0, 200, 720, 300), clickable = true, packageName = "com.whatsapp"),
        ),
    )

    private fun planner(provider: LlmProvider, device: Device, events: MutableList<AgentEvent> = mutableListOf()) =
        Planner(provider, device, gate, PlannerConfig(maxTurns = 5), onEvent = { events += it })

    @Test
    fun runsLinesAndFinishes() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("tap #3\ntype #1 \"On my way\"\ntap #2\ndone \"Sent\""), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("tell mom I'm on my way")
        assertEquals(Outcome.Done("Sent"), outcome)
        assertEquals(listOf("tap #3", "type #1 \"On my way\"", "tap #2"), device.executed)
        assertEquals(listOf("Tap \"Send\"?"), device.asked)
        assertTrue(provider.requests.single().text.contains("#2 button \"Send\""))
    }

    @Test
    fun declinedAskStopsTheTask() = runTest {
        val device = FakeDevice(chat, approve = false)
        val provider = ScriptedProvider(listOf("type #1 \"hi\"\ntap #2\ndone \"Sent\""), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("say hi")
        assertIs<Outcome.Stopped>(outcome)
        assertEquals(listOf("type #1 \"hi\""), device.executed)
    }

    @Test
    fun failureEndsTheTurnAndIsReported() = runTest {
        val device = FakeDevice(chat).apply { failNext = "stale_target" }
        val provider = ScriptedProvider(listOf("tap #3\ntap #3", "tap #3\ndone \"ok\""), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("open mom's chat")
        assertEquals(Outcome.Done("ok"), outcome)
        assertEquals(listOf("tap #3", "tap #3"), device.executed)
        assertTrue(provider.requests[1].text.contains("failed: tap #3 (stale_target)"))
    }

    @Test
    fun unknownElementsAndOpenEndTheTurn() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("tap #99\ntap #3", "open \"Chrome\"\ntap #3", "done"), chunkDelayMs = 0)
        planner(provider, device).run("x")
        assertEquals(listOf("open \"Chrome\""), device.executed)
        assertTrue(provider.requests[1].text.contains("no element #99"))
    }

    @Test
    fun takeoverStops() = runTest {
        val device = FakeDevice(chat).apply { takeoverReason = "You touched the screen." }
        val outcome = planner(ScriptedProvider(listOf("tap #3"), chunkDelayMs = 0), device).run("x")
        assertEquals(Outcome.Stopped("You touched the screen."), outcome)
        assertTrue(device.executed.isEmpty())
    }

    @Test
    fun idleTurnsStop() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(List(5) { "hmm, thinking" }, chunkDelayMs = 0)
        val outcome = planner(provider, device).run("x")
        assertIs<Outcome.Stopped>(outcome)
        assertEquals(3, provider.calls)
    }

    @Test
    fun instantCommandsSkipTheModel() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(emptyList(), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("Open YouTube.")
        assertIs<Outcome.Done>(outcome)
        assertEquals(listOf("open \"YouTube\""), device.executed)
        assertEquals(0, provider.calls)
    }

    @Test
    fun retryableErrorsRetryThenFail() = runTest {
        var calls = 0
        val flaky = object : LlmProvider {
            override val displayName = "flaky"
            override val host = "x"
            override fun stream(request: LlmRequest): Flow<String> = flow {
                calls++
                throw LlmException("overloaded", 529, retryable = true)
            }
        }
        val outcome = planner(flaky, FakeDevice(chat)).run("do it")
        assertIs<Outcome.Failed>(outcome)
        assertEquals(3, calls)
    }

    private fun checked(provider: LlmProvider, device: Device, checker: LlmProvider) =
        Planner(provider, device, gate, PlannerConfig(maxTurns = 5), judge = ChatJudge(checker))

    @Test
    fun doneCheckEndsTheTaskBeforeTheNextAction() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("tap #3", "type #1 \"hi\"", "done \"x\""), chunkDelayMs = 0)
        val checker = ScriptedProvider(listOf("YES Mom's chat is open"), chunkDelayMs = 0)
        val outcome = checked(provider, device, checker).run("open mom's chat")
        assertEquals(Outcome.Done("Mom's chat is open"), outcome)
        assertEquals(listOf("tap #3"), device.executed)
        assertEquals(1, checker.calls)
        assertTrue(checker.requests.single().text.contains("ok: tap #3"))
    }

    @Test
    fun doneCheckCutsAPlannerThatIsStillWriting() = runTest {
        val device = FakeDevice(chat)
        // The planner takes 1.2 s to its first word, the check 0.4 s: the task ends on the check.
        val provider = ScriptedProvider({ n, _ -> if (n == 0) "tap #3" else "done \"planner\"" }, chunkDelayMs = 0, firstWordMs = 1_200)
        val checker = ScriptedProvider({ _, _ -> "YES check" }, chunkDelayMs = 0, firstWordMs = 400)
        val start = testScheduler.currentTime
        val outcome = checked(provider, device, checker).run("open mom's chat")
        assertEquals(Outcome.Done("check"), outcome)
        assertEquals(1_200 + 400, testScheduler.currentTime - start)
    }

    @Test
    fun doneCheckNoOrFailureLetsThePlannerContinue() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("tap #3", "type #1 \"hi\"", "done \"typed\""), chunkDelayMs = 0)
        val outcome = checked(provider, device, ScriptedProvider(listOf("NO", "NO"), chunkDelayMs = 0)).run("type hi to mom")
        assertEquals(Outcome.Done("typed"), outcome)
        assertEquals(listOf("tap #3", "type #1 \"hi\""), device.executed)

        val broken = object : LlmProvider {
            override val displayName = "broken"
            override val host = "x"
            override fun stream(request: LlmRequest): Flow<String> = flow { throw LlmException("down") }
        }
        val device2 = FakeDevice(chat)
        val provider2 = ScriptedProvider(listOf("tap #3", "type #1 \"hi\"", "done \"typed\""), chunkDelayMs = 0)
        assertEquals(Outcome.Done("typed"), checked(provider2, device2, broken).run("type hi to mom"))
        assertEquals(2, device2.executed.size)
    }

    @Test
    fun noVisibleChangeIsReportedAndSkipsTheDoneCheck() = runTest {
        val device = FakeDevice(chat).apply { changes = false }
        val provider = ScriptedProvider(listOf("tap #3", "done \"gave up\""), chunkDelayMs = 0)
        val checker = ScriptedProvider(listOf("YES wrongly done"), chunkDelayMs = 0)
        val outcome = checked(provider, device, checker).run("open mom's chat")
        assertEquals(Outcome.Done("gave up"), outcome)
        assertEquals(0, checker.calls)
        assertTrue(provider.requests[1].text.contains("no visible change after tap #3"))
    }

    @Test
    fun instantMatcherIsConservative() {
        assertEquals(listOf("scroll down"), InstantCommands.match("scroll down"))
        assertEquals(listOf("back"), InstantCommands.match("Go back."))
        assertEquals(listOf("home"), InstantCommands.match("go to the home screen"))
        val apps = { n: String -> n.lowercase() in setOf("google maps", "youtube") }
        assertEquals(listOf("open \"Google Maps\""), InstantCommands.match("please open Google Maps", apps))
        assertEquals(null, InstantCommands.match("open mom's chat", apps))
        assertEquals(null, InstantCommands.match("open WhatsApp and message mom", apps))
        assertEquals(null, InstantCommands.match("open the settings for wifi"))
        assertEquals(null, InstantCommands.match("send mom a message"))
    }

    @Test
    fun adultTasksAreRefusedBeforeTheModelSeesThem() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("open \"Chrome\""), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("find some porn videos")
        assertEquals(Outcome.Stopped(ContentFilter.REFUSAL), outcome)
        assertEquals(0, provider.calls)
        assertTrue(device.executed.isEmpty())
    }

    @Test
    fun aQuestionsAnswerReachesTheNextTurn() = runTest {
        val device = FakeDevice(chat).apply { answers += "Tell her I'm running late" }
        val events = mutableListOf<AgentEvent>()
        val provider = ScriptedProvider(
            listOf("ask \"What should the message say?\"\ntap #3", "tap #3\ndone \"Sent\""),
            chunkDelayMs = 0,
        )
        val outcome = planner(provider, device, events).run("message mom")
        assertEquals(Outcome.Done("Sent"), outcome)
        assertEquals(listOf("What should the message say?"), device.questions)
        assertEquals(listOf("tap #3"), device.executed, "the line after ask waits for the answer")
        assertTrue(provider.requests[1].text.contains("the user said \"Tell her I'm running late\""))
        assertTrue(events.any { it is AgentEvent.Questioned && it.answer == "Tell her I'm running late" })
    }

    @Test
    fun noAnswerStopsTheTask() = runTest {
        val device = FakeDevice(chat).apply { answers += null }
        val provider = ScriptedProvider(listOf("ask \"Which Mom?\"", "tap #3"), chunkDelayMs = 0)
        val outcome = planner(provider, device).run("call mom")
        assertIs<Outcome.Stopped>(outcome)
        assertTrue(device.executed.isEmpty())
    }

    @Test
    fun questionsForSecretsAreRefusedAndNeverReachTheUser() = runTest {
        val device = FakeDevice(chat)
        val provider = ScriptedProvider(listOf("ask \"What is your UPI PIN?\"", "done \"ok\""), chunkDelayMs = 0)
        planner(provider, device).run("check my balance")
        assertTrue(device.questions.isEmpty())
        assertTrue(provider.requests[1].text.contains("refused question"))
    }

    @Test
    fun anAnswerCanAskForAMessageButScreenTextCannot() = runTest {
        val relaxed = SafetyGate("app.glider.agent", askBeforeMessages = false, askBeforeCalls = false)
        fun run(answer: String) = run {
            val device = FakeDevice(chat).apply { answers += answer }
            val provider = ScriptedProvider(listOf("ask \"What should I do for her?\"", "tap #2\ndone \"ok\""), chunkDelayMs = 0)
            device to provider
        }
        val (yes, p1) = run("Send her a message that I'm on my way")
        Planner(p1, yes, relaxed, PlannerConfig(maxTurns = 5)).run("help mom")
        assertTrue(yes.asked.isEmpty(), "the user's answer asked to send")
        assertEquals(listOf("tap #2"), yes.executed)

        val (no, p2) = run("Just open her chat")
        Planner(p2, no, relaxed, PlannerConfig(maxTurns = 5)).run("help mom")
        assertEquals(listOf("Tap \"Send\"?"), no.asked, "nobody asked to send, so Glider asks")
    }

    @Test
    fun aPaymentButtonIsRefusedAndNeverTapped() = runTest {
        val shop = Observation(
            jpeg = chat.jpeg, width = 720, height = 1600, packageName = "com.whatsapp", appLabel = "WhatsApp",
            elements = chat.elements + Element(4, "button", "Pay ₹500", Rect(0, 400, 720, 480), clickable = true, packageName = "com.whatsapp"),
        )
        val device = FakeDevice(shop)
        val events = mutableListOf<AgentEvent>()
        planner(ScriptedProvider(listOf("tap #4", "done \"stopped\""), chunkDelayMs = 0), device, events).run("pay the electricity bill")
        assertTrue(device.executed.isEmpty())
        assertTrue(device.asked.isEmpty())
        assertTrue(events.any { it is AgentEvent.Denied && it.reason == SafetyGate.BAN_PAY })
    }
}
