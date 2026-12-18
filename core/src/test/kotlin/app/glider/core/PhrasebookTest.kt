package app.glider.core

import app.glider.core.agent.AgentEvent
import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.commands.Command
import app.glider.core.commands.Contact
import app.glider.core.llm.ScriptedProvider
import app.glider.core.phrases.MarwariStarter
import app.glider.core.phrases.Phrase
import app.glider.core.phrases.Phrasebook
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhrasebookTest {
    private val book = MarwariStarter.all

    private fun means(text: String) = Phrasebook.match(text, book)?.phrase?.means

    @Test
    fun herRequestsMatchEvenWhenTheRecognizerSpellsThemLikeHindi() {
        assertEquals("Play bhajans on YouTube", means("भजन सुणा दयो"))
        assertEquals("Play bhajans on YouTube", means("भजन सुना दियो"))
        assertEquals("Play bhajans on YouTube", means("भजन लगा दो"))
        assertEquals("Play bhajans on YouTube", means("bhajan suna dyo"))
        assertEquals("Turn the volume down", means("आवाज धीमी कर दो"))
        assertEquals("Turn the volume up", means("आवाज़ ऊंची कर दयो जी"))
        assertEquals("Say what time it is now", means("कितरा बज ग्या"))
    }

    @Test
    fun otherSentencesAreLeftToTheModel() {
        assertNull(means("राहुल को मैसेज भेजो कि मैं आ रही हूँ"))
        assertNull(means("WhatsApp पर पापा की फोटो दिखाओ"))
        assertNull(means("आवाज"))
        assertNull(means(""))
        // Up and down differ by one word: never confused.
        assertEquals("Turn the volume up", means("आवाज ऊंची कर दयो"))
        assertEquals("Turn the volume down", means("आवाज धीमी कर दयो"))
    }

    @Test
    fun everyStarterRequestIsFoundAsItselfAndNeverAsAnother() {
        for (p in MarwariStarter.requests) {
            for (said in p.said) {
                assertEquals(p.means, Phrasebook.match(said, book)?.phrase?.means, said)
            }
        }
        val all = MarwariStarter.all
        assertTrue(all.all { it.said.isNotEmpty() && it.said.all(String::isNotBlank) && it.means.isNotBlank() && it.starter })
        assertTrue(MarwariStarter.words.size >= 80 && MarwariStarter.requests.size >= 20)
    }

    @Test
    fun clearlyDifferentMeaningsThatFitAlikeAreNotGuessed() {
        val tie = listOf(
            Phrase(listOf("भजन लगा दयो"), "Play bhajans on YouTube"),
            Phrase(listOf("भजन लगा दयो"), "Play bhajans on Spotify"),
        )
        assertNull(Phrasebook.match("भजन लगा दयो", tie))
    }

    @Test
    fun herWordsAreSwappedForTheQuickCommands() {
        assertEquals("बेटा ने फोन लगा दो", Phrasebook.expand("छोरो ने फोन लगा दयो", book))
        assertEquals("बेटा ने फोन लगा दो", Phrasebook.expand("छोरा ने फोन लगा दयो", book))
        assertEquals("open YouTube", Phrasebook.expand("open YouTube", book))
    }

    @Test
    fun theModelSeesTheMostRelevantEntriesFirstWithinABudget() {
        val lines = Phrasebook.forPrompt("छोरी ने कांई कियो", book, 400)
        assertTrue(lines.first().contains("छोरी") || lines.first().contains("कांई"), lines.first())
        assertTrue(lines.sumOf { it.length + 1 } <= 400 + lines.last().length)
        assertTrue(lines.any { "“कांई” / “काईं” = क्या (what)" == it }, lines.toString())
        assertEquals("“भजन सुणा दयो” / “भजन लगा दयो” means: Play bhajans on YouTube", Phrasebook.line(MarwariStarter.requests[4]))
    }

    private class Phone : Device {
        val executed = mutableListOf<Command.Acting>()
        val asked = mutableListOf<String>()
        override suspend fun observe() = Observation(null, 720, 1600, emptyList(), "com.google.android.apps.nexuslauncher", "Home")
        override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
            executed += cmd
            return ExecResult.OK
        }
        override suspend fun confirm(ask: Verdict.Confirm): Boolean {
            asked += ask.question
            return true
        }
        override suspend fun say(text: String) {}
        override suspend fun settle(maxMs: Long) = true
        override suspend fun contacts() = listOf(Contact("1", "Rahul Sharma", listOf("beta")), Contact("2", "Papa Ji"))
    }

    @Test
    fun aKnownRequestRunsWhatTheFamilyWroteWithoutTheModel() = runTest {
        val phone = Phone()
        val events = mutableListOf<AgentEvent>()
        val provider = ScriptedProvider(emptyList(), chunkDelayMs = 0)
        val outcome = Planner(provider, phone, SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0, phrases = book), onEvent = { events += it })
            .run("बेटा ने फोन लगा दियो")
        assertIs<Outcome.Done>(outcome)
        assertEquals(AgentEvent.Understood("बेटा ने फोन लगा दियो", "Call beta"), events.filterIsInstance<AgentEvent.Understood>().single())
        assertEquals("Rahul Sharma", assertIs<Command.Call>(phone.executed.single()).contact?.name)
        assertEquals(listOf("Call Rahul Sharma?"), phone.asked) // still asks before calling
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun herWordsLetAQuickCommandRunToo() = runTest {
        val phone = Phone()
        Planner(ScriptedProvider(emptyList(), chunkDelayMs = 0), phone, SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0, phrases = book))
            .run("छोरो ने फोन लगा दयो")
        assertEquals("Rahul Sharma", assertIs<Command.Call>(phone.executed.single()).contact?.name)
    }

    @Test
    fun theModelGetsTheMeaningWhatSheSaidAndHerWords() = runTest {
        val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
        Planner(provider, Phone(), SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0, phrases = book)).run("भजन सुना दियो")
        val text = provider.requests.first().text
        assertTrue(text.startsWith("Task: Play bhajans on YouTube"), text)
        assertTrue("The user said “भजन सुना दियो”; their family set that to mean the task above." in text, text)
        assertTrue("This user's own words and phrases, from their family:" in text, text)
        // A task that is not in the phrasebook still gets her words, for the model to read it.
        val other = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
        Planner(other, Phone(), SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0, phrases = book)).run("कोनी, बीनणी ने मैसेज भेज दयो")
        val t2 = other.requests.first().text
        assertTrue(t2.startsWith("Task: कोनी, बीनणी ने मैसेज भेज दयो"), t2)
        assertTrue("“कोनी” / “कोनि” = नहीं (no, not)" in t2 && "“बीनणी” = बहू (daughter-in-law)" in t2, t2)
    }

    @Test
    fun withoutAPhrasebookNothingChanges() = runTest {
        val provider = ScriptedProvider(listOf("done \"ok\""), chunkDelayMs = 0)
        Planner(provider, Phone(), SafetyGate("app.glider.agent"), PlannerConfig(settleMs = 0)).run("भजन सुना दियो")
        val text = provider.requests.first().text
        assertTrue(text.startsWith("Task: भजन सुना दियो") && "own words" !in text && "family set" !in text, text)
    }
}
