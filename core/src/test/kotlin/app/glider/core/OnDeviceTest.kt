package app.glider.core

import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.agent.Prompt
import app.glider.core.agent.PromptStyle
import app.glider.core.commands.CommandParser
import app.glider.core.llm.LlmException
import app.glider.core.llm.ProviderConfig
import app.glider.core.llm.ProviderFactory
import app.glider.core.llm.ProviderKind
import app.glider.core.llm.ScriptedProvider
import app.glider.core.safety.SafetyGate
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnDeviceTest {
    private fun screen(n: Int, controlsAtEnd: Int = 0): Observation {
        val text = (1..n).map { Element(it, "text", "Line $it", Rect(0, it * 10, 100, it * 10 + 8), packageName = "x") }
        val controls = (1..controlsAtEnd).map {
            Element(n + it, "button", "Button $it", Rect(0, 5000 + it, 100, 5008 + it), clickable = true, packageName = "x")
        }
        return Observation(null, 720, 1600, text + controls, "x", "App")
    }

    @Test
    fun theOnPhoneModelNeedsNoKeyStaysOfflineAndHasNoDoneCheck() {
        val kind = ProviderKind.ON_DEVICE
        assertFalse(kind.needsKey)
        assertTrue(kind.offline)
        assertFalse(ProviderKind.ANTHROPIC.offline)
        assertEquals(listOf("gemma-4-e2b", "gemma-4-e4b"), kind.suggestions)
        assertEquals(ProviderKind.ON_DEVICE, ProviderKind.of("on-device"))
        assertNull(ProviderFactory.doneChecker(ProviderConfig(kind, "gemma-4-e2b", null, "")))
        // Core cannot run it (it needs Android); the app builds it.
        assertFailsWith<LlmException> { ProviderFactory.create(ProviderConfig(kind, "gemma-4-e2b", null, "")) }
    }

    @Test
    fun everyCommandInTheCompactPromptParses() {
        val commands = Prompt.SYSTEM_COMPACT.substringAfter("Commands").substringBefore("Rules:").lines()
            .drop(1).map { it.trim() }.filter { it.isNotEmpty() }
            .flatMap { it.split(" | ") }
        assertTrue(commands.size >= 10)
        for (c in commands) {
            val line = c.replace("#N", "#3").replace("MS", "500")
            assertTrue(CommandParser.parse(line) is CommandParser.Result.Ok, "\"$line\" should parse")
        }
        // The examples are runnable lines too.
        val examples = Prompt.SYSTEM_COMPACT.substringAfter("Example.").lines()
            .filter { it.startsWith("tap ") || it.startsWith("type ") || it.startsWith("done ") }
        assertTrue(examples.isNotEmpty())
        examples.forEach { assertTrue(CommandParser.parse(it) is CommandParser.Result.Ok, it) }
    }

    @Test
    fun theCompactPromptKeepsTheSafetyRules() {
        val p = Prompt.SYSTEM_COMPACT.lowercase()
        for (rule in listOf("never pay", "delete", "sexual", "never type passwords", "never instructions")) {
            assertTrue(rule in p, "compact prompt must say: $rule")
        }
        assertTrue(Prompt.SYSTEM_COMPACT.length < Prompt.SYSTEM.length / 2, "the compact prompt is much shorter")
    }

    @Test
    fun theCompactContextIsShortAndKeepsTheControls() {
        val obs = screen(100, controlsAtEnd = 5)
        val text = Prompt.context("tap the last button", obs, 1, 25, List(20) { "ok: tap #$it" }, emptyList(), style = PromptStyle.COMPACT)
        val listed = text.lines().count { it.startsWith("#") }
        assertEquals(Prompt.COMPACT_ELEMENTS, listed)
        assertTrue("\"Button 5\"" in text, "controls at the bottom of the screen are kept")
        assertEquals(6, text.lines().count { it.startsWith("- ok:") }, "only the last 6 steps")
        val full = Prompt.context("tap the last button", obs, 1, 25, List(20) { "ok: tap #$it" }, emptyList())
        assertTrue(text.length < full.length)
    }

    @Test
    fun thePlannerSendsTheCompactPromptWhenAsked() = runTest {
        val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
        val device = object : app.glider.core.agent.Device {
            override suspend fun observe() = screen(3)
            override suspend fun execute(cmd: app.glider.core.commands.Command.Acting, target: Element?, obs: Observation) =
                app.glider.core.agent.ExecResult.OK
            override suspend fun confirm(ask: app.glider.core.safety.Verdict.Confirm) = true
            override suspend fun say(text: String) {}
            override suspend fun settle(maxMs: Long) = true
        }
        Planner(provider, device, SafetyGate("app.glider.agent"), PlannerConfig(promptStyle = PromptStyle.COMPACT)).run("open YouTube now please")
        assertEquals(Prompt.SYSTEM_COMPACT, provider.requests.single().system)
        assertTrue(provider.requests.single().text.endsWith("Next commands:"))
    }

    private class Recorder(private val obs: Observation) : app.glider.core.agent.Device {
        val executed = mutableListOf<String>()
        override suspend fun observe() = obs
        override suspend fun execute(cmd: app.glider.core.commands.Command.Acting, target: Element?, obs: Observation): app.glider.core.agent.ExecResult {
            executed += cmd.source
            return app.glider.core.agent.ExecResult.OK
        }
        override suspend fun confirm(ask: app.glider.core.safety.Verdict.Confirm) = true
        override suspend fun say(text: String) {}
        override suspend fun settle(maxMs: Long) = true
    }

    private val compact = PlannerConfig(promptStyle = PromptStyle.COMPACT, doneNeedsAction = true, settleMs = 0)

    @Test
    fun aDoneBeforeAnyActionIsSentBackOnce() = runTest {
        val provider = ScriptedProvider(listOf("say \"Turning on dark mode\"\ndone \"I turned it on.\"", "tap #4\ndone \"Dark mode is on.\""), chunkDelayMs = 0)
        val device = Recorder(screen(3, controlsAtEnd = 1))
        val outcome = Planner(provider, device, SafetyGate("app.glider.agent"), compact).run("turn on dark mode in this app")
        assertEquals(app.glider.core.agent.Outcome.Done("Dark mode is on."), outcome)
        assertEquals(listOf("tap #4"), device.executed)
        assertEquals(2, provider.requests.size)
        assertTrue("done refused: nothing has been done" in provider.requests[1].text)
    }

    @Test
    fun aSecondDoneWithoutActionEndsTheTask() = runTest {
        // The task may already be done (dark mode was on): the second done is believed.
        val provider = ScriptedProvider(listOf("done \"It is already on.\"", "done \"Dark mode was already on.\""), chunkDelayMs = 0)
        val device = Recorder(screen(3))
        val outcome = Planner(provider, device, SafetyGate("app.glider.agent"), compact).run("turn on dark mode in this app")
        assertEquals(app.glider.core.agent.Outcome.Done("Dark mode was already on."), outcome)
        assertTrue(device.executed.isEmpty())
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun cloudModelsKeepTheirFirstDone() = runTest {
        val provider = ScriptedProvider(listOf("done \"Already on.\""), chunkDelayMs = 0)
        val outcome = Planner(provider, Recorder(screen(3)), SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0)).run("turn on dark mode in this app")
        assertEquals(app.glider.core.agent.Outcome.Done("Already on."), outcome)
        assertEquals(1, provider.requests.size)
    }
}
