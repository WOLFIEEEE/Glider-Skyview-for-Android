package app.glider.core

import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.agent.Judge
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.commands.Command
import app.glider.core.commands.Direction
import app.glider.core.commands.Target
import app.glider.core.llm.JevJudge
import app.glider.core.llm.LlmException
import app.glider.core.llm.ScriptedProvider
import app.glider.core.safety.Risk
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val screen = Observation(
    jpeg = byteArrayOf(9, 9, 9), width = 720, height = 1600, packageName = "com.whatsapp", appLabel = "WhatsApp",
    elements = listOf(
        Element(1, "field", "", Rect(20, 1480, 600, 1560), editable = true, hint = "Ketik pesan", packageName = "com.whatsapp"),
        Element(2, "button", "Kirim", Rect(620, 1480, 700, 1560), clickable = true, viewId = "com.whatsapp:id/kirim", packageName = "com.whatsapp"),
        Element(3, "button", "Ibu", Rect(0, 200, 720, 300), clickable = true, packageName = "com.whatsapp"),
        Element(4, "button", "Send", Rect(0, 400, 200, 480), clickable = true, packageName = "com.whatsapp"),
    ),
)

/** A local stand-in for OpenRouter's Decisions API. */
private class FakeDecisions(private val reply: (String) -> Pair<Int, String>) {
    val bodies = mutableListOf<String>()
    val paths = mutableListOf<String>()
    val auth = mutableListOf<String?>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val body = ex.requestBody.readBytes().decodeToString()
            bodies += body
            paths += ex.requestURI.path
            auth += ex.requestHeaders.getFirst("Authorization")
            val (code, text) = reply(body)
            val bytes = text.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        start()
    }
    val baseUrl get() = "http://127.0.0.1:${server.address.port}/api/v1"
    fun stop() = server.stop(0)
}

class JevTest {
    private var fake: FakeDecisions? = null

    @AfterTest
    fun stop() {
        fake?.stop()
    }

    private fun jev(reply: (String) -> Pair<Int, String>): JevJudge {
        val f = FakeDecisions(reply).also { fake = it }
        return JevJudge("sk-or-test-key-123456", baseUrl = f.baseUrl)
    }

    @Test
    fun doneUsesANoulQuestionTextOnlyAndTheThreshold() = runBlocking {
        val judge = jev { 200 to """{"id":"d1","answers":{"done":{"type":"noul","noul":0.91,"confidence":0.91}}}""" }
        val summary = judge.done("Send Ibu a message", screen, listOf("ok: tap #3", "ok: type #1 \"halo\""))
        assertEquals("Done: Send Ibu a message", summary)

        val f = fake!!
        assertEquals("/api/v1/decisions", f.paths.single())
        assertEquals("Bearer sk-or-test-key-123456", f.auth.single())
        val body = Json.parseToJsonElement(f.bodies.single()).jsonObject
        assertEquals("typesafe/jev-1.14", body["model"]!!.jsonPrimitive.content)
        val q = body["questions"]!!.jsonObject["done"]!!.jsonObject
        assertEquals("noul", q["type"]!!.jsonPrimitive.content)
        val state = body["state"]!!.jsonPrimitive.content
        assertTrue(state.contains("Task: Send Ibu a message") && state.contains("#2 button \"Kirim\""))
        assertFalse(f.bodies.single().contains("image"), "Jev never gets the screenshot")
    }

    @Test
    fun lowProbabilityOrRefusalIsNotDone() = runBlocking {
        assertNull(jev { 200 to """{"answers":{"done":{"type":"noul","noul":0.6}}}""" }.done("x", screen, emptyList()))
        fake?.stop()
        assertNull(jev { 200 to """{"answers":{"done":{"type":"refusal"}}}""" }.done("x", screen, emptyList()))
    }

    @Test
    fun riskNamesTheMostLikelyEffect() = runBlocking {
        val judge = jev {
            200 to """{"answers":{"effect":{"type":"choice","choice":"send","probabilities":
                {"send":0.71,"delete":0.02,"pay":0.01,"call":0.01,"account":0.0,"permission":0.0,"none":0.25}}}}"""
        }
        val kirim = screen.element(2)!!
        assertEquals(Risk.SEND, judge.risk("Send Ibu a message", Command.Tap(Target.Ref(2), "tap #2"), kirim, screen))
        val q = Json.parseToJsonElement(fake!!.bodies.single()).jsonObject["questions"]!!.jsonObject["effect"]!!.jsonObject
        assertEquals("choice", q["type"]!!.jsonPrimitive.content)
        assertEquals(JevJudge.EFFECTS.map { it.first }.toSet(), q["criteria"]!!.jsonObject.keys)
        val state = Json.parseToJsonElement(fake!!.bodies.single()).jsonObject["state"]!!.jsonPrimitive.content
        assertTrue(state.startsWith("Action: tap the button \"Kirim\" (view id: kirim)"))
    }

    @Test
    fun riskAddsUpTheRiskyEffects() {
        fun answers(text: String) = Json.parseToJsonElement(text).jsonObject
        // No single effect reaches 0.5, together they do: ask, naming the largest.
        val split = answers("""{"effect":{"type":"choice","choice":"none","probabilities":{"send":0.3,"delete":0.25,"none":0.45}}}""")
        assertEquals(Risk.SEND, JevJudge.riskOf(split, 0.5))
        val calm = answers("""{"effect":{"type":"choice","choice":"none","probabilities":{"send":0.1,"none":0.9}}}""")
        assertNull(JevJudge.riskOf(calm, 0.5))
        val noProbs = answers("""{"effect":{"type":"choice","choice":"pay"}}""")
        assertEquals(Risk.PAY, JevJudge.riskOf(noProbs, 0.5))
        assertNull(JevJudge.riskOf(answers("""{"effect":{"type":"refusal"}}"""), 0.5))
    }

    @Test
    fun errorsAreReportedWithoutTheKey() = runBlocking {
        val judge = jev { 401 to """{"error":{"message":"Invalid key sk-or-test-key-123456"}}""" }
        val e = assertFailsWith<LlmException> { judge.done("x", screen, emptyList()) }
        assertFalse(e.message!!.contains("sk-or-test-key-123456"))
        assertEquals(401, e.status)
    }

    @Test
    fun typeSafeDirectUsesItsOwnPathAndModel() = runBlocking {
        val f = FakeDecisions { 200 to """{"answers":{"done":{"type":"noul","noul":0.2}}}""" }.also { fake = it }
        val judge = JevJudge("ts-key-123456789", JevJudge.Endpoint.TYPESAFE, baseUrl = "http://127.0.0.1:${f.baseUrl.substringAfter("127.0.0.1:").substringBefore('/')}/v1")
        assertNull(judge.done("x", screen, emptyList()))
        assertEquals("/v1/systemone", f.paths.single())
        assertEquals("jev-latest", Json.parseToJsonElement(f.bodies.single()).jsonObject["model"]!!.jsonPrimitive.content)
    }
}

/** A judge whose risk answers are scripted. */
private class ScriptedJudge(
    private val risks: Map<String, Risk?> = emptyMap(),
    private val delayMs: Long = 0,
    private val fail: Boolean = false,
) : Judge {
    override val displayName = "scripted judge"
    override val host = "x"
    override val checksRisk = true
    val asked = mutableListOf<String>()
    override suspend fun done(task: String, obs: Observation, history: List<String>): String? = null
    override suspend fun risk(task: String, cmd: Command.Acting, target: Element?, obs: Observation): Risk? {
        asked += cmd.source
        if (delayMs > 0) delay(delayMs)
        if (fail) throw LlmException("down")
        return risks[target?.label]
    }
}

private class RecordingDevice(val obs: Observation) : Device {
    val executed = mutableListOf<String>()
    val asks = mutableListOf<String>()
    override suspend fun observe() = obs
    override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
        executed += cmd.source
        return ExecResult.OK
    }
    override suspend fun confirm(ask: Verdict.Confirm): Boolean {
        asks += "${ask.question} ${ask.risk}"
        return true
    }
    override suspend fun say(text: String) {}
    override suspend fun settle(maxMs: Long) = true
}

class RiskCheckTest {
    private fun run(judge: Judge, script: String, asksOff: Boolean = false): Pair<RecordingDevice, Outcome> = runBlockingTest {
        val device = RecordingDevice(screen)
        val gate = SafetyGate("app.glider.agent", askBeforeMessages = !asksOff, askBeforeCalls = !asksOff)
        val outcome = Planner(ScriptedProvider(listOf(script), chunkDelayMs = 0), device, gate, PlannerConfig(maxTurns = 1), judge = judge)
            .run("send Ibu halo")
        device to outcome
    }

    private fun <T> runBlockingTest(block: suspend kotlinx.coroutines.test.TestScope.() -> T): T {
        var result: T? = null
        runTest { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    @Test
    fun aRiskyTapInAnyLanguageAsks() {
        val judge = ScriptedJudge(mapOf("Kirim" to Risk.SEND))
        val (device, _) = run(judge, "tap #3\ntype #1 \"halo\"\ntap #2\ndone \"sent\"")
        assertEquals(listOf("Tap \"Kirim\"? SEND"), device.asks)
        assertEquals(listOf("tap #3", "tap #2"), judge.asked, "typing is not checked")
        assertEquals(3, device.executed.size)
    }

    @Test
    fun theJudgeNeverRemovesAnAskOrRunsWhenTheGateAlreadyAsks() {
        val judge = ScriptedJudge(mapOf("Send" to null))
        val (device, _) = run(judge, "tap #4\ndone \"sent\"")
        assertEquals(listOf("Tap \"Send\"? SEND"), device.asks)
        assertTrue(judge.asked.isEmpty())
    }

    @Test
    fun noAnswerInTimeOrAnErrorLetsTheTapRun() {
        val slow = ScriptedJudge(mapOf("Kirim" to Risk.SEND), delayMs = 5_000)
        val (device, _) = run(slow, "tap #2\ndone \"sent\"")
        assertTrue(device.asks.isEmpty())
        assertEquals(listOf("tap #2"), device.executed)

        val broken = ScriptedJudge(fail = true)
        val (device2, _) = run(broken, "tap #2\ndone \"sent\"")
        assertEquals(listOf("tap #2"), device2.executed)
    }

    @Test
    fun withMessageAsksOffAJudgedSendRunsWhenTheTaskAskedToSend() {
        val judge = ScriptedJudge(mapOf("Kirim" to Risk.SEND))
        val (device, _) = run(judge, "tap #2\ndone \"sent\"", asksOff = true)
        assertTrue(device.asks.isEmpty())
        assertEquals(listOf("tap #2"), judge.asked)
        assertEquals(listOf("tap #2"), device.executed)
    }

    @Test
    fun aPaymentTheJudgeSpotsIsRefusedEvenWithAsksOff() {
        val judge = ScriptedJudge(mapOf("Kirim" to Risk.PAY))
        val (device, _) = run(judge, "tap #2\ndone \"sent\"", asksOff = true)
        assertTrue(device.asks.isEmpty())
        assertTrue(device.executed.isEmpty())
    }

    @Test
    fun whichTapsAreChecked() {
        val btn = screen.element(2)!!
        assertTrue(Planner.needsRiskCheck(Command.Tap(Target.Ref(2), ""), btn))
        assertTrue(Planner.needsRiskCheck(Command.Tap(Target.Point(5, 5), ""), null))
        assertTrue(Planner.needsRiskCheck(Command.Tap(Target.Ref(9), ""), btn.copy(label = "")))
        assertFalse(Planner.needsRiskCheck(Command.Tap(Target.Ref(1), ""), screen.element(1)!!), "fields are not checked")
        assertFalse(Planner.needsRiskCheck(Command.Scroll(Direction.DOWN, null, ""), null))
        assertFalse(Planner.needsRiskCheck(Command.Type("x", 1, ""), screen.element(1)!!))
        val row = btn.copy(label = "Network & internet · Wi-Fi, mobile, data usage, and hotspot")
        assertFalse(Planner.needsRiskCheck(Command.Tap(Target.Ref(9), ""), row), "long rows are navigation")
    }
}
