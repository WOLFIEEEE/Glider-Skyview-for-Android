package app.glider.core

import app.glider.core.agent.AgentEvent
import app.glider.core.agent.Answers
import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.agent.InstantCommands
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.agent.Telling
import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.DeviceAction
import app.glider.core.commands.TellWhat
import app.glider.core.llm.ScriptedProvider
import app.glider.core.phrases.MarwariStarter
import app.glider.core.phrases.Phrase
import app.glider.core.safety.AppAccess
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HearingAndControlsTest {
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 18, h, m, 0, 0, ZoneId.of("Asia/Kolkata"))

    @Test
    fun timeIsSaidTheWayPeopleSayIt() {
        assertEquals("अभी दोपहर के 3 बजे हैं।", Telling.time(at(15, 0), "Hindi"))
        assertEquals("अभी दोपहर के सवा 3 बजे हैं।", Telling.time(at(15, 15), "Marwari"))
        assertEquals("अभी दोपहर के साढ़े 3 बजे हैं।", Telling.time(at(15, 30), "Hindi"))
        assertEquals("अभी दोपहर के डेढ़ बजे हैं।", Telling.time(at(13, 30), "Hindi"))
        assertEquals("अभी रात के ढाई बजे हैं।", Telling.time(at(2, 30), "Hindi"))
        assertEquals("अभी शाम के पौने 4 बजे हैं।", Telling.time(at(15, 45), "Hindi"))
        assertEquals("अभी दोपहर के पौने दो बजे हैं।", Telling.time(at(13, 45), "Hindi"))
        assertEquals("अभी सुबह के 9 बजकर 7 मिनट हुए हैं।", Telling.time(at(9, 7), "Hindi"))
        assertEquals("अभी रात के 12 बजकर 5 मिनट हुए हैं।", Telling.time(at(0, 5), "Hindi"))
        assertEquals("It's 3:20 in the afternoon.", Telling.time(at(15, 20), null))
        assertEquals("आज शुक्रवार, 18 दिसंबर है।", Telling.date(at(9, 0), "Marwari"))
        assertEquals("Today is Friday, 18 December.", Telling.date(at(9, 0), "English (India)"))
    }

    @Test
    fun yesIsOnlyAClearYes() {
        for (a in listOf("हाँ", "हां जी", "haan ji", "हुकम", "yes please", "जी", "ठीक है", "ok")) assertTrue(Answers.isYes(a), a)
        for (a in listOf("नहीं", "koni", "ना ना", "", null, "maybe", "हाँ नहीं", "पता नहीं")) assertFalse(Answers.isYes(a), a)
    }

    @Test
    fun phoneControlsParseAndRunWithoutTheModel() {
        fun parse(l: String) = (CommandParser.parse(l) as CommandParser.Result.Ok).command
        assertEquals(DeviceAction.VOLUME_UP, (parse("volume up") as Command.Device).action)
        assertEquals(DeviceAction.TORCH_OFF, (parse("flashlight off") as Command.Device).action)
        assertEquals(DeviceAction.DIMMER, (parse("brightness down") as Command.Device).action)
        assertEquals(TellWhat.TIME, (parse("time") as Command.Tell).what)
        assertIs<CommandParser.Result.Error>(CommandParser.parse("volume loud"))
        fun m(t: String) = InstantCommands.match(t)
        // The starter phrasebook's meanings, and plain English and Hindi.
        assertEquals(listOf("volume up"), m("Turn the volume up"))
        assertEquals(listOf("volume down"), m("Turn the volume down"))
        assertEquals(listOf("torch on"), m("Turn on the flashlight"))
        assertEquals(listOf("torch off"), m("Turn off the flashlight"))
        assertEquals(listOf("brightness up"), m("Make the screen brighter"))
        assertEquals(listOf("brightness down"), m("Make the screen dimmer"))
        assertEquals(listOf("time"), m("Say what time it is now"))
        assertEquals(listOf("date"), m("Say today's date and day"))
        assertEquals(listOf("volume up"), m("आवाज़ बढ़ा दो"))
        assertEquals(listOf("volume down"), m("awaaz kam karo"))
        assertEquals(listOf("torch on"), m("टॉर्च जला दो"))
        assertEquals(listOf("time"), m("कितने बजे हैं"))
        assertEquals(listOf("date"), m("aaj kya tareekh hai"))
        // Every starter request whose meaning is a phone control or the time runs without the model.
        val controls = setOf("volume up", "volume down", "torch on", "torch off", "brightness up", "brightness down", "time", "date")
        val direct = MarwariStarter.requests.map { it.means }.filter { m(it)?.singleOrNull() in controls }
        assertEquals(8, direct.size, direct.toString())
        // Calls and "go back" skip the model as well.
        assertEquals(11, MarwariStarter.requests.count { m(it.means) != null })
    }

    private class Phone(var answer: String? = null) : Device {
        val executed = mutableListOf<Command.Acting>()
        val said = mutableListOf<String>()
        val questions = mutableListOf<String>()
        override suspend fun observe() = Observation(null, 720, 1600, emptyList(), "com.google.android.apps.nexuslauncher", "Home")
        override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
            executed += cmd
            return ExecResult.OK
        }
        override suspend fun confirm(ask: Verdict.Confirm) = true
        override suspend fun say(text: String) { said += text }
        override suspend fun settle(maxMs: Long) = true
        override suspend fun ask(question: String): String? {
            questions += question
            return answer
        }
    }

    private val book = MarwariStarter.all
    private fun config(ask: Boolean = false) = PlannerConfig(settleMs = 0, phrases = book, askNearMatches = ask, replyLanguage = "Marwari", now = { at(15, 30) })

    @Test
    fun herRequestForTheTimeIsAnsweredOnThePhone() = runTest {
        val phone = Phone()
        val provider = ScriptedProvider(emptyList(), chunkDelayMs = 0)
        val outcome = Planner(provider, phone, SafetyGate("app.glider.agent"), config()).run("कितरा बजग्या")
        assertEquals(Outcome.Done("अभी दोपहर के साढ़े 3 बजे हैं।"), outcome)
        assertEquals(listOf("अभी दोपहर के साढ़े 3 बजे हैं।"), phone.said)
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun phoneControlsWorkEvenWhenAppsAreLimited() = runTest {
        val phone = Phone()
        val gate = SafetyGate("app.glider.agent", apps = AppAccess(setOf("com.google.android.youtube"), listOf("YouTube")))
        val outcome = Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), phone, gate, config()).run("आवाज ऊंची कर दयो")
        assertEquals(Outcome.Done("Volume up."), outcome)
        assertEquals(DeviceAction.VOLUME_UP, assertIs<Command.Device>(phone.executed.single()).action)
    }

    @Test
    fun theRecognizersSecondGuessCanBeTheOneThatMatches() = runTest {
        val phone = Phone()
        val events = mutableListOf<AgentEvent>()
        Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), phone, SafetyGate("app.glider.agent"), config(), onEvent = { events += it })
            .run("बजन सुन दिया", heard = listOf("बजन सुन दिया", "भजन सुना दियो"))
        assertEquals("Play bhajans on YouTube", events.filterIsInstance<AgentEvent.Understood>().single().meaning)
    }

    private val one = listOf(Phrase(listOf("भजन सुणा दयो"), "Play bhajans on YouTube"))

    @Test
    fun aNearMatchIsAskedAboutAndAYesTeachesTheNewWording() = runTest {
        val phone = Phone(answer = "हाँ")
        val events = mutableListOf<AgentEvent>()
        val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
        val near = "भजन सुना दो मम्मी के लिए"
        Planner(provider, phone, SafetyGate("app.glider.agent"), config(ask = true).copy(phrases = one), onEvent = { events += it }).run(near)
        assertEquals(listOf("आपका मतलब है: “भजन सुणा दयो”?"), phone.questions)
        assertEquals(AgentEvent.Learned(near, "Play bhajans on YouTube"), events.filterIsInstance<AgentEvent.Learned>().single())
        assertTrue(provider.requests.first().text.startsWith("Task: Play bhajans on YouTube"))
    }

    @Test
    fun aNoOrNoAnswerLeavesTheSentenceToTheModel() = runTest {
        for (answer in listOf("नहीं", null)) {
            val phone = Phone(answer = answer)
            val events = mutableListOf<AgentEvent>()
            val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
            Planner(provider, phone, SafetyGate("app.glider.agent"), config(ask = true).copy(phrases = one), onEvent = { events += it })
                .run("भजन सुना दो मम्मी के लिए")
            assertTrue(events.none { it is AgentEvent.Learned || it is AgentEvent.Understood }, "$answer")
            assertTrue(provider.requests.first().text.startsWith("Task: भजन सुना दो मम्मी के लिए"))
        }
        // Typed tasks are not asked about.
        val typed = Phone(answer = "हाँ")
        Planner(ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0), typed, SafetyGate("app.glider.agent"), config(ask = false).copy(phrases = one))
            .run("भजन सुना दो मम्मी के लिए")
        assertTrue(typed.questions.isEmpty())
    }
}
