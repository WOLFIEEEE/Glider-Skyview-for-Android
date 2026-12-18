package app.glider.core.agent

import app.glider.core.commands.TellWhat
import app.glider.core.commands.DeviceAction
import app.glider.core.phrases.Phrasebook
import app.glider.core.phrases.Phrase
import app.glider.core.people.ContactMatcher
import app.glider.core.commands.Contact
import app.glider.core.commands.MessageVia
import app.glider.core.commands.CallVia
import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.LineSplitter
import app.glider.core.commands.Target
import app.glider.core.llm.LlmException
import app.glider.core.llm.LlmProvider
import app.glider.core.llm.LlmRequest
import app.glider.core.safety.ContentFilter
import app.glider.core.safety.SafetyGate
import app.glider.core.safety.TaskScope
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the planner needs from the phone. The Android app implements it with an AccessibilityService. */
interface Device {
    suspend fun observe(): Observation
    suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult

    /** Ask the user; false on deny, timeout or stop. */
    suspend fun confirm(ask: Verdict.Confirm): Boolean
    suspend fun say(text: String)

    /** Ask the user a question (spoken and shown) and wait for the answer; null when none came. */
    suspend fun ask(question: String): String? = null

    /**
     * Wait until the screen has reacted to the last action and calmed down, at most about [maxMs].
     * Returns false when nothing on screen changed at all.
     */
    suspend fun settle(maxMs: Long): Boolean

    /** A reason once the user took over (touched the screen), else null. */
    fun takeover(): String? = null

    /** True when [name] is an installed app's name, so "open <name>" can skip the model. */
    fun isAppName(name: String): Boolean = false

    /** The phone's contacts, with the user's nicknames; null when Glider may not read them. */
    suspend fun contacts(): List<Contact>? = null
}

data class ExecResult(val ok: Boolean, val detail: String = "") {
    companion object {
        val OK = ExecResult(true)
        fun fail(detail: String) = ExecResult(false, detail)
    }
}

sealed interface Outcome {
    val message: String

    data class Done(override val message: String) : Outcome
    data class Stopped(override val message: String) : Outcome
    data class Failed(override val message: String) : Outcome
}

sealed interface AgentEvent {
    data class Status(val text: String) : AgentEvent

    /** The task was one of the person's phrasebook requests: [said] means [meaning]. */
    data class Understood(val said: String, val meaning: String) : AgentEvent

    /** The user said yes to "did you mean…?": [said] is a new way of saying the request that means [meaning]. */
    data class Learned(val said: String, val meaning: String) : AgentEvent
    data class Observed(val turn: Int, val ms: Long, val app: String, val elements: Int, val secure: Boolean) : AgentEvent
    /** The text sent with this turn's screenshot. */
    data class Planning(val turn: Int, val context: String, val imageBytes: Int) : AgentEvent
    data class FirstText(val turn: Int, val ms: Long) : AgentEvent
    data class Line(val turn: Int, val line: String) : AgentEvent
    /** [target] is the element the command acted on, when there was one (for readable step lists). */
    data class Acted(
        val turn: Int,
        val line: String,
        val ok: Boolean,
        val detail: String,
        val ms: Long,
        val target: Element? = null,
    ) : AgentEvent
    data class Asked(val question: String, val approved: Boolean) : AgentEvent
    data class Denied(val line: String, val reason: String) : AgentEvent
    data class Said(val text: String) : AgentEvent

    /** Glider asked the user a question; [answer] null means no answer came. */
    data class Questioned(val question: String, val answer: String?) : AgentEvent

    /** The fast "is the task done?" check that ran alongside a turn. */
    data class DoneCheck(val turn: Int, val done: Boolean, val ms: Long) : AgentEvent

    /** The judge's risk check on a tap the gate allowed; [risk] null means it found none. */
    data class RiskCheck(val line: String, val risk: app.glider.core.safety.Risk?, val ms: Long) : AgentEvent
    data class Error(val message: String) : AgentEvent
    data class Finished(val outcome: Outcome) : AgentEvent
}

data class PlannerConfig(
    val maxTurns: Int = 25,
    val maxActionsPerTurn: Int = 5,
    val maxIdleTurns: Int = 3,
    val settleMs: Long = 1_200,
    val llmRetries: Int = 2,
    val doneCheckTimeoutMs: Long = 6_000,
    /** A risk check that takes longer lets the tap run, as it would without a judge. */
    val riskCheckTimeoutMs: Long = 1_500,
    /** Questions Glider may ask the user in one task. */
    val maxQuestions: Int = 4,
    /** The full prompt for cloud models; the compact one for small models on the phone. */
    val promptStyle: PromptStyle = PromptStyle.FULL,
    /**
     * Send back the first "done" that comes before any action, once, as small models often
     * declare a task finished without doing it. A second "done" ends the task (it may truly be
     * done already, like dark mode that was on).
     */
    val doneNeedsAction: Boolean = false,
    /** The language the user chose to speak (an English name, like "Hindi"), or null for any. */
    val replyLanguage: String? = null,
    /** How calls and messages go, unless the task names an app. Video calls use WhatsApp. */
    val callVia: CallVia = CallVia.PHONE,
    /** null: the model picks the app (usually the one the user names). */
    val messageVia: MessageVia? = null,
    /** The person's phrasebook: their requests and words, written by their family. */
    val phrases: List<Phrase> = emptyList(),
    /** Ask "did you mean…?" for a near phrasebook match (spoken tasks), and learn from a yes. */
    val askNearMatches: Boolean = false,
    /** The time of day, for "what time is it?". */
    val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() },
)

/**
 * The agent loop: observe, stream the plan, run each line the moment it is
 * complete (through the safety gate), settle, repeat until `done`.
 *
 * With a [judge] (a fast model, or Jev), every turn after one that acted also
 * asks it "is the task done?" on the same screen, while the planner is already
 * writing. The turn's first action waits for that answer; a yes ends the task
 * without spending another planner turn (Freefall's early done). A judge that
 * checks risk also looks at taps the safety gate allowed and can turn them into
 * asks, never the other way round.
 */
class Planner(
    private val provider: LlmProvider,
    private val device: Device,
    private val gate: SafetyGate,
    private val config: PlannerConfig = PlannerConfig(),
    private val onEvent: (AgentEvent) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val judge: Judge? = null,
) {
    /** Ends the current turn; with [outcome], ends the task. */
    private class EndTurn(val outcome: Outcome? = null) : Exception(null, null, false, false)

    private val history = mutableListOf<String>()
    private val notes = mutableListOf<String>()
    private var actedInTask = 0

    /** What the user actually said, when a phrasebook request turned it into a task. */
    private var said: String? = null

    /** The recognizer's other guesses for a spoken task. */
    private var heard: List<String> = emptyList()

    /** What Glider last told the user (the time, the date), for the summary of a quick request. */
    private var told: String? = null
    private var earlyDoneSentBack = false

    /** The user's answers to Glider's questions, trusted like the task. */
    private val answers = mutableListOf<Pair<String, String>>()

    /** What the user's own words asked for (see [TaskScope]); widened only by their answers. */
    private var scope = TaskScope.NONE

    /** Runs [task]; [heard] are the speech recognizer's other guesses for it, best first. */
    suspend fun run(task: String, heard: List<String> = emptyList()): Outcome {
        this.heard = heard
        val outcome = try {
            runInner(task.trim())
        } catch (e: LlmException) {
            Outcome.Failed(e.message ?: "The model failed.")
        }
        onEvent(AgentEvent.Finished(outcome))
        return outcome
    }

    private suspend fun runInner(task: String): Outcome {
        if (task.isEmpty()) return Outcome.Stopped("Nothing to do.")
        if (ContentFilter.isAdult(task)) return Outcome.Stopped(ContentFilter.REFUSAL)
        // A request from the person's phrasebook runs what their family wrote it means. Every guess
        // the recognizer made counts: the second guess is often the one the family recorded.
        val texts = (listOf(task) + heard).map(String::trim).filter(String::isNotEmpty).distinct()
        var known = Phrasebook.matchAny(texts, config.phrases)
        if (known == null && config.askNearMatches) {
            Phrasebook.near(texts, config.phrases)?.let { near ->
                val question = Phrasebook.didYouMean(near.said, config.replyLanguage)
                onEvent(AgentEvent.Status("Asking you"))
                val answer = device.ask(question)
                onEvent(AgentEvent.Questioned(question, answer))
                if (Answers.isYes(answer)) {
                    known = near
                    onEvent(AgentEvent.Learned(task, near.phrase.means))
                }
            }
        }
        known?.let { onEvent(AgentEvent.Understood(task, it.phrase.means)) }
        val meant = known?.phrase?.means?.trim() ?: task
        if (ContentFilter.isAdult(meant)) return Outcome.Stopped(ContentFilter.REFUSAL)
        said = if (known != null) task else null
        scope = TaskScope.of(task) + TaskScope.of(meant)
        return runMeant(meant)
    }

    private suspend fun runMeant(task: String): Outcome {
        val quick = InstantCommands.match(task) { device.isAppName(it) }
            ?: Phrasebook.expand(task, config.phrases).takeIf { it != task }?.let { InstantCommands.match(it) { device.isAppName(it) } }
        quick?.let { lines ->
            onEvent(AgentEvent.Status("Running \"${lines.joinToString("; ")}\""))
            val obs = device.observe()
            val turn = Turn(0, obs, null, task)
            var needsModel = false
            for (line in lines) {
                try {
                    turn.handle(line)
                } catch (e: EndTurn) {
                    e.outcome?.let { return it }
                    val last = history.lastOrNull().orEmpty()
                    // Several contacts fit: the model asks which one, in the user's language.
                    if (last.startsWith(PEOPLE_CHOICE)) {
                        needsModel = true
                        break
                    }
                    if (!last.startsWith("ok:")) return Outcome.Stopped(plainReason(last))
                }
            }
            if (!needsModel) return Outcome.Done(instantSummary(lines))
        }

        var idle = 0
        var checkNext = false
        for (n in 1..config.maxTurns) {
            device.takeover()?.let { return Outcome.Stopped(it) }
            onEvent(AgentEvent.Status(if (n == 1) "Looking at the screen" else "Checking the result"))
            val t0 = clock()
            val obs = device.observe()
            onEvent(AgentEvent.Observed(n, clock() - t0, obs.appLabel.ifBlank { obs.packageName }, obs.elements.size, obs.secureScreen))

            val (outcome, turn) = coroutineScope {
                val check = if (checkNext && judge != null) async { doneCheck(n, task, obs) } else null
                val t = Turn(n, obs, check, task)
                val planning = async { t.plan(task) }
                // A "done" from the check ends the turn at once, even while the planner is still writing.
                // The planner cannot have acted yet: its first action waits for the check.
                var early: String? = null
                val watch = check?.let { c -> launch { c.await()?.let { early = it; planning.cancel() } } }
                val out = try {
                    planning.await()
                } catch (e: CancellationException) {
                    early?.let { Outcome.Done(it) } ?: throw e
                }
                watch?.cancel()
                check?.cancel()
                out to t
            }
            outcome?.let { return it }
            actedInTask += turn.acted

            if (turn.acted == 0) {
                checkNext = false
                idle++
                if (idle >= config.maxIdleTurns) {
                    return if (turn.said) Outcome.Done(turn.lastSaid) else Outcome.Stopped("Glider is not making progress, so it stopped.")
                }
            } else {
                idle = 0
                val changed = device.settle(config.settleMs)
                val last = turn.lastActing
                if (!changed && (last is Command.Tap || last is Command.DoubleTap || last is Command.LongPress || last is Command.Enter)) {
                    history += "no visible change after ${last.source}: check the target, or try another control"
                }
                checkNext = changed && !turn.failed
            }
        }
        return Outcome.Stopped("Stopped after ${config.maxTurns} turns without finishing.")
    }

    /** Asks the fast model whether the task is already complete; its summary when yes. */
    private suspend fun doneCheck(n: Int, task: String, obs: Observation): String? {
        val j = judge ?: return null
        val t0 = clock()
        val summary = try {
            withTimeoutOrNull(config.doneCheckTimeoutMs) { j.done(task, obs, history.toList()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onEvent(AgentEvent.Error("done check: ${e.message}"))
            null
        }
        onEvent(AgentEvent.DoneCheck(n, summary != null, clock() - t0))
        return summary
    }

    /**
     * The judge's view of a tap the gate allowed, decided by the gate's own rules (a payment it spots
     * is refused, a send asks unless the user's scope allows it); null when it found nothing, or did
     * not answer in time.
     */
    private suspend fun riskCheck(task: String, cmd: Command.Acting, target: Element?, obs: Observation): Verdict? {
        val j = judge ?: return null
        if (!j.checksRisk || !needsRiskCheck(cmd, target)) return null
        onEvent(AgentEvent.Status("Checking that this is safe"))
        val t0 = clock()
        val risk = try {
            withTimeoutOrNull(config.riskCheckTimeoutMs) { j.risk(task, cmd, target, obs) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onEvent(AgentEvent.Error("risk check: ${e.message}"))
            null
        }
        onEvent(AgentEvent.RiskCheck(cmd.source, risk, clock() - t0))
        return risk?.let { gate.decide(Verdict.Confirm(gate.questionFor(cmd, target), it), scope) }
    }

    private inner class Turn(val n: Int, val obs: Observation, check: Deferred<String?>?, val task: String = "") {
        var acted = 0
        var said = false
        var lastSaid = ""
        var failed = false
        var lastActing: Command.Acting? = null
        private var unreadable = 0
        private var pendingCheck = check

        /** Waits for the done check, once; ends the task when it says done. */
        private suspend fun awaitCheck() {
            val c = pendingCheck ?: return
            pendingCheck = null
            c.await()?.let { throw EndTurn(Outcome.Done(it)) }
        }

        /** Streams one plan; returns an outcome when the task ends. */
        suspend fun plan(task: String): Outcome? {
            val request = LlmRequest(
                system = Prompt.system(config.promptStyle),
                text = Prompt.context(task, obs, n, config.maxTurns, history, notes, answers, config.promptStyle, config.replyLanguage, userSettings(task)),
                imageJpeg = obs.jpeg,
            )
            onEvent(AgentEvent.Planning(n, request.text, request.imageJpeg?.size ?: 0))
            var attempt = 0
            while (true) {
                val splitter = LineSplitter()
                val t0 = clock()
                var first = true
                try {
                    onEvent(AgentEvent.Status("Thinking"))
                    provider.stream(request).collect { chunk ->
                        if (first) {
                            first = false
                            onEvent(AgentEvent.FirstText(n, clock() - t0))
                        }
                        for (line in splitter.feed(chunk)) handle(line)
                    }
                    splitter.finish()?.let { handle(it) }
                    awaitCheck()
                    return null
                } catch (e: EndTurn) {
                    return e.outcome
                } catch (e: LlmException) {
                    onEvent(AgentEvent.Error(e.message ?: "model error"))
                    // Lines already ran: do not replay the same request on top of them.
                    if (acted > 0 || said) return null
                    if (!e.retryable || attempt >= config.llmRetries) throw e
                    attempt++
                    delay(1_000L * attempt)
                } catch (e: java.io.IOException) {
                    onEvent(AgentEvent.Error("Network: ${e.message}"))
                    if (acted > 0 || said) return null
                    if (attempt >= config.llmRetries) throw LlmException("Network error: ${e.message}")
                    attempt++
                    delay(1_000L * attempt)
                }
            }
        }

        suspend fun handle(line: String) {
            val parsed = when (val r = CommandParser.parse(line)) {
                CommandParser.Result.Skip -> return
                is CommandParser.Result.Error -> {
                    history += "unreadable: \"${r.line.take(80)}\" (${r.reason})"
                    if (++unreadable >= 3) throw EndTurn()
                    return
                }
                is CommandParser.Result.Ok -> r.command
            }
            onEvent(AgentEvent.Line(n, parsed.source))
            when (parsed) {
                is Command.Done -> {
                    if (config.doneNeedsAction && actedInTask + acted == 0 && !earlyDoneSentBack) {
                        earlyDoneSentBack = true
                        history += "done refused: nothing has been done on the phone yet. Do the task with commands; " +
                            "write done only when the screen shows it is finished."
                        throw EndTurn()
                    }
                    throw EndTurn(Outcome.Done(parsed.summary.ifBlank { "Done." }))
                }
                is Command.Say -> {
                    said = true
                    lastSaid = parsed.text
                    device.say(parsed.text)
                    onEvent(AgentEvent.Said(parsed.text))
                    history += "said: \"${parsed.text.take(80)}\""
                }
                is Command.Note -> notes += parsed.text
                is Command.Tell -> {
                    val text = when (parsed.what) {
                        TellWhat.TIME -> Telling.time(config.now(), config.replyLanguage)
                        TellWhat.DATE -> Telling.date(config.now(), config.replyLanguage)
                    }
                    told = text
                    device.say(text)
                    onEvent(AgentEvent.Said(text))
                    history += "said: \"${text.take(80)}\""
                }
                is Command.Ask -> ask(parsed.text)
                is Command.Wait -> {
                    delay(parsed.ms)
                    history += "waited ${parsed.ms} ms"
                }
                is Command.Acting -> act(parsed)
            }
        }

        /** Asks the user, then ends the turn so the next plan sees the answer. */
        private suspend fun ask(question: String) {
            awaitCheck()
            val refusal = when {
                answers.size >= config.maxQuestions -> "no more questions in this task: decide, or say what is missing and finish"
                else -> gate.checkQuestion(question)
            }
            if (refusal != null) {
                history += "refused question: \"${question.take(80)}\" ($refusal)"
                onEvent(AgentEvent.Denied("ask \"${question.take(80)}\"", refusal))
                throw EndTurn()
            }
            onEvent(AgentEvent.Status("Asking you"))
            val answer = device.ask(question)?.trim()?.takeIf { it.isNotEmpty() }
            onEvent(AgentEvent.Questioned(question, answer))
            if (answer == null) throw EndTurn(Outcome.Stopped("Glider asked \"${question.take(80)}\" and got no answer."))
            if (ContentFilter.isAdult(answer)) throw EndTurn(Outcome.Stopped(ContentFilter.REFUSAL))
            answers += question to answer
            scope += TaskScope.of(answer)
            throw EndTurn()
        }

        private suspend fun act(planned: Command.Acting) {
            awaitCheck()
            if (acted >= config.maxActionsPerTurn) throw EndTurn()
            device.takeover()?.let { throw EndTurn(Outcome.Stopped(it)) }
            val cmd = findPerson(planned)

            val (target, problem) = resolve(cmd, obs)
            if (problem != null) {
                failed = true
                history += "failed: ${cmd.source} ($problem)"
                onEvent(AgentEvent.Acted(n, cmd.source, false, problem, 0, target))
                throw EndTurn()
            }

            val gateVerdict = gate.check(cmd, target, obs, scope)
            val verdict = if (gateVerdict == Verdict.Allow) riskCheck(task, cmd, target, obs) ?: gateVerdict else gateVerdict
            when (verdict) {
                is Verdict.Deny -> {
                    failed = true
                    history += "refused: ${cmd.source} (${verdict.reason})"
                    onEvent(AgentEvent.Denied(cmd.source, verdict.reason))
                    throw EndTurn()
                }
                is Verdict.Confirm -> {
                    onEvent(AgentEvent.Status("Waiting for your OK"))
                    val ok = device.confirm(verdict)
                    onEvent(AgentEvent.Asked(verdict.question, ok))
                    if (!ok) throw EndTurn(Outcome.Stopped("Stopped: you did not approve \"${verdict.question}\""))
                    history += "you approved: ${verdict.question}"
                }
                Verdict.Allow -> Unit
            }

            onEvent(AgentEvent.Status(statusOf(cmd, target)))
            val t0 = clock()
            val result = device.execute(cmd, target, obs)
            acted++
            lastActing = cmd
            if (!result.ok) failed = true
            onEvent(AgentEvent.Acted(n, cmd.source, result.ok, result.detail, clock() - t0, target))
            history += if (result.ok) "ok: ${cmd.source}" else "failed: ${cmd.source} (${result.detail})"
            if (!result.ok) throw EndTurn()
            // The rest of this plan was written for a screen that is gone.
            if (cmd is Command.Open || cmd is Command.Global || cmd is Command.Enter || cmd is Command.Call || cmd is Command.Message) {
                throw EndTurn()
            }
        }

        /**
         * A call or message with the person found in the phone's contacts, and the app it goes
         * through. When several people fit, or none, the model hears it and asks or explains;
         * only the names of the few that fit are shown to it.
         */
        private suspend fun findPerson(cmd: Command.Acting): Command.Acting {
            val (name, what) = when (cmd) {
                is Command.Call -> cmd.name to if (cmd.video) "video call" else "call"
                is Command.Message -> cmd.name to "message"
                else -> return cmd
            }
            fun stop(note: String): Nothing {
                failed = true
                history += note
                onEvent(AgentEvent.Acted(n, cmd.source, false, note, 0, null))
                throw EndTurn()
            }
            val all = device.contacts()
                ?: stop("failed: $what \"$name\" (Glider may not read your contacts yet: allow it in Glider's Settings › People and calls)")
            return when (val m = ContactMatcher.match(name, all)) {
                is ContactMatcher.Match.Found -> when (cmd) {
                    is Command.Call -> cmd.copy(contact = m.contact, via = if (cmd.video) CallVia.WHATSAPP else cmd.via ?: config.callVia)
                    is Command.Message -> cmd.copy(contact = m.contact, via = cmd.via ?: config.messageVia ?: MessageVia.WHATSAPP)
                    else -> cmd
                }
                is ContactMatcher.Match.Several ->
                    stop("$PEOPLE_CHOICE $what \"$name\": ${m.contacts.joinToString(", ") { "\"${it.name}\"" }} all fit. Ask the user which one, then write the command again with that exact name.")
                ContactMatcher.Match.None ->
                    stop("failed: $what \"$name\" (no contact is named \"$name\")")
            }
        }
    }

    /**
     * The user's settings the model must follow: allowed apps, how calls and messages go, and
     * their own words, most relevant first (fewer for a small model on the phone).
     */
    private fun userSettings(task: String): List<String> = buildList {
        said?.let { add("The user said “${it.take(120)}”; their family set that to mean the task above.") }
        val budget = if (config.promptStyle == PromptStyle.COMPACT) 500 else 1_800
        val words = Phrasebook.forPrompt(said ?: task, config.phrases, budget)
        if (words.isNotEmpty()) add("This user's own words and phrases, from their family: " + words.joinToString("; "))
        val apps = gate.apps
        if (apps.limited) {
            add("Apps you may use: ${apps.list}. Never open or use any other app. If the task needs another app, say so in one sentence and write done.")
        }
        add("Calls go through ${config.callVia.title}; video calls through WhatsApp.")
        config.messageVia?.let { add("Messages go through ${it.title}.") }
    }

    private fun instantSummary(lines: List<String>): String {
        told?.let { return it }
        val device = lines.mapNotNull { (CommandParser.parse(it) as? CommandParser.Result.Ok)?.command as? Command.Device }
        if (device.size == lines.size && device.isNotEmpty()) return device.joinToString(" ") { DEVICE_DONE.getValue(it.action) }
        return "Done: ${lines.joinToString("; ")}"
    }

    /** A history line as words for the user: 'refused: open "Chrome" (Chrome is not allowed…)' → its reason. */
    private fun plainReason(line: String): String {
        val reason = Regex("""^(?:refused|failed): .*? \((.+)\)$""").find(line)?.groupValues?.get(1)
        return (reason ?: line).ifEmpty { "Stopped." }.replaceFirstChar { it.uppercase() }.let { if (it.endsWith(".") || it.endsWith(")")) it else "$it." }
    }

    private fun statusOf(cmd: Command.Acting, target: Element?): String {
        val name = target?.label?.ifBlank { target.hint }?.take(30)
        return when (cmd) {
            is Command.Tap -> if (name.isNullOrBlank()) "Tapping" else "Tapping \"$name\""
            is Command.LongPress -> "Long-pressing" + (name?.let { " \"$it\"" } ?: "")
            is Command.DoubleTap -> "Double-tapping"
            is Command.Swipe -> "Swiping"
            is Command.Scroll -> "Scrolling ${cmd.direction.name.lowercase()}"
            is Command.Type -> "Typing"
            is Command.Clear -> "Clearing a field"
            is Command.Enter -> "Pressing Enter"
            is Command.Global -> cmd.action.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
            is Command.Open -> "Opening ${cmd.target.take(40)}"
            is Command.Call -> (if (cmd.video) "Video calling " else "Calling ") + (cmd.contact?.name ?: cmd.name).take(30)
            is Command.Message -> "Writing to ${(cmd.contact?.name ?: cmd.name).take(30)}"
            is Command.Device -> DEVICE_WORDS.getValue(cmd.action)
        }
    }

    companion object {
        /** How the history marks a call or message that waits for the user to pick the person. */
        const val PEOPLE_CHOICE = "choose a person:"

        private val DEVICE_WORDS = mapOf(
            DeviceAction.VOLUME_UP to "Turning the volume up", DeviceAction.VOLUME_DOWN to "Turning the volume down",
            DeviceAction.TORCH_ON to "Turning on the torch", DeviceAction.TORCH_OFF to "Turning off the torch",
            DeviceAction.BRIGHTER to "Making the screen brighter", DeviceAction.DIMMER to "Making the screen dimmer",
        )
        private val DEVICE_DONE = mapOf(
            DeviceAction.VOLUME_UP to "Volume up.", DeviceAction.VOLUME_DOWN to "Volume down.",
            DeviceAction.TORCH_ON to "The torch is on.", DeviceAction.TORCH_OFF to "The torch is off.",
            DeviceAction.BRIGHTER to "The screen is brighter.", DeviceAction.DIMMER to "The screen is dimmer.",
        )

        /**
         * Which taps the judge's risk check looks at: taps on things that read like a button or a
         * menu item (a short label, or none), which is where Send, Delete or Pay live in any
         * language. Typing, scrolling, long rows of text and fields go straight through.
         */
        fun needsRiskCheck(cmd: Command.Acting, target: Element?): Boolean {
            if (cmd !is Command.Tap && cmd !is Command.LongPress && cmd !is Command.DoubleTap) return false
            if (target == null) return true
            if (target.editable) return false
            val label = target.label.ifBlank { target.hint }.trim()
            if (label.isEmpty()) return true
            return label.length <= 40 && label.split(Regex("\\s+")).size <= 4
        }

        /** The element a command acts on, or why it cannot run. */
        fun resolve(cmd: Command.Acting, obs: Observation): Pair<Element?, String?> {
            fun ref(id: Int): Pair<Element?, String?> =
                obs.element(id)?.let { it to null } ?: (null to "no element #$id on this screen")

            fun point(x: Int, y: Int): Pair<Element?, String?> =
                if (!obs.inBounds(x, y)) null to "$x,$y is outside the ${obs.width}x${obs.height} screenshot"
                else obs.hitTest(x, y) to null

            fun at(t: Target) = when (t) {
                is Target.Ref -> ref(t.id)
                is Target.Point -> point(t.x, t.y)
            }

            return when (cmd) {
                is Command.Tap -> at(cmd.at)
                is Command.LongPress -> at(cmd.at)
                is Command.DoubleTap -> at(cmd.at)
                is Command.Swipe -> when {
                    !obs.inBounds(cmd.x1, cmd.y1) || !obs.inBounds(cmd.x2, cmd.y2) ->
                        null to "the swipe leaves the ${obs.width}x${obs.height} screenshot"
                    else -> obs.hitTest(cmd.x1, cmd.y1) to null
                }
                is Command.Scroll -> cmd.element?.let { ref(it) } ?: (null to null)
                is Command.Type -> cmd.element?.let { ref(it) }
                    ?: (obs.focused?.let { it to null } ?: (null to "no field is focused; use type #N \"text\""))
                is Command.Clear -> ref(cmd.element)
                is Command.Enter -> obs.focused to null
                is Command.Global, is Command.Open, is Command.Call, is Command.Message, is Command.Device -> null to null
            }
        }
    }
}

/** Requests that need no model: matched whole, run through the same gate. */
object InstantCommands {
    private val LEAD = Regex("""^(?:please |hey glider,? |glider,? )""")

    fun match(task: String, isAppName: (String) -> Boolean = { false }): List<String>? {
        val t = LEAD.replace(task.lowercase().trim().trimEnd('.', '!', '?', '।'), "").trim()
        Regex("""^scroll (down|up|left|right)(?: a (?:bit|little))?$""").find(t)?.let {
            return listOf("scroll ${it.groupValues[1]}")
        }
        if (t == "back" || t == "go back") return listOf("back")
        if (Regex("""^(?:go )?(?:to )?(?:the )?home(?: ?screen)?$""").matches(t)) return listOf("home")
        if (Regex("""^(?:show |open )?(?:the )?(?:recent apps|recents|app switcher)$""").matches(t)) return listOf("recents")
        if (Regex("""^(?:show |open |pull down )?(?:the |my )?notifications?(?: shade| panel)?$""").matches(t)) {
            return listOf("notifications")
        }
        call(t, task)?.let { return listOf(it) }
        control(t)?.let { return listOf(it) }
        val open = Regex("""^(?:open|launch|start) (?:the )?(.+?)(?: app)?$""").find(t)
            // Hindi and Marwari, in Latin letters or Devanagari: "YouTube kholo", "WhatsApp खोल दयो".
            ?: Regex("""^(.+?)(?: app)? (?:kholo|khol do|kholiye|kholna|khol dyo|kholo ni|खोलो|खोल दो|खोलिए|खोलना|खोल दयो|खोलो नी|खोल दीजो)$""").find(t)
        open?.let { m ->
            val name = m.groupValues[1].trim()
            val compound = Regex("""\b(?:and|then|to|in|on|with|for|from|aur|ka|ki|ke|me|mein)\b|,""").containsMatchIn(name)
            if (!compound && name.split(' ').size <= 4 && isAppName(name)) {
                // Keep the user's own spelling of the name.
                val original = task.trim().trimEnd('.', '!', '?', '।')
                val start = original.lowercase().lastIndexOf(name)
                val shown = if (start >= 0) original.substring(start, start + name.length) else name
                return listOf("open \"$shown\"")
            }
        }
        return null
    }

    /**
     * Phone controls and the time, said plainly in English or Hindi: "turn the volume up",
     * "आवाज़ कम करो", "torch jalao", "कितने बजे हैं". The phrasebook's meanings land here too.
     */
    private fun control(t: String): String? {
        val volume = """(?:the )?(?:volume|sound|आवाज़?|awaa?z|वॉल्यूम)"""
        val torch = """(?:the )?(?:flashlight|torch|टॉर्च|बत्ती|batti)"""
        val screen = """(?:the )?(?:screen|brightness|ब्राइटनेस|रोशनी|उजाला|roshni)"""
        val up = """(?:बढ़ा|बढ़ाओ|बढ़ा दो|बढ़ाइए|तेज़? कर(?:ो| दो)|ऊंची कर(?:ो| दो)|ज़्यादा कर(?:ो| दो)|badhao|badha do|tez karo|tej karo|tez kar do|zyada karo)"""
        val down = """(?:कम कर(?:ो| दो)|धीमी कर(?:ो| दो)|धीरे कर(?:ो| दो)|घटा(?:ओ| दो)|kam karo|kam kar do|dheemi karo|dhire karo)"""
        val on = """(?:जला(?:ओ| दो)|चालू कर(?:ो| दो)|ऑन कर(?:ो| दो)|jalao|jala do|on karo|on kar do|chalu karo)"""
        val off = """(?:बंद कर(?:ो| दो)|बुझा(?:ओ| दो)|ऑफ़? कर(?:ो| दो)|band karo|band kar do|bujhao|off karo)"""
        val rules = listOf(
            "volume up" to listOf("""^(?:turn $volume up|turn up $volume|$volume up|louder|make it louder|increase $volume|raise $volume)$""", """^$volume $up$"""),
            "volume down" to listOf("""^(?:turn $volume down|turn down $volume|$volume down|quieter|softer|make it quieter|lower $volume|decrease $volume)$""", """^$volume $down$"""),
            "torch on" to listOf("""^(?:turn on $torch|turn $torch on|switch on $torch|$torch on)$""", """^$torch $on$"""),
            "torch off" to listOf("""^(?:turn off $torch|turn $torch off|switch off $torch|$torch off)$""", """^$torch $off$"""),
            "brightness up" to listOf("""^(?:make $screen brighter|$screen brighter|brightness up|increase (?:the )?brightness|turn up (?:the )?brightness)$""", """^$screen $up$"""),
            "brightness down" to listOf("""^(?:make $screen dimmer|$screen dimmer|brightness down|decrease (?:the )?brightness|lower (?:the )?brightness|turn down (?:the )?brightness)$""", """^$screen $down$"""),
            "time" to listOf("""^(?:what time is it(?: now)?|what's the time|tell me the time|say what time it is(?: now)?|the time|time)$""", """^(?:कितने बजे (?:हैं|है)|टाइम क्या (?:हुआ|है)|समय क्या (?:हुआ|है)|kitne baje (?:hain|hai)|time kya (?:hua|hai))$"""),
            "date" to listOf("""^(?:what(?:'s| is) the date(?: today)?|what's today's date|today's date|what day is it(?: today)?|say today's date(?: and day)?)$""", """^(?:आज क्या तारीख है|आज कौन सा दिन है|आज कौनसा दिन है|aaj kya tareekh hai|aaj kaun sa din hai)$"""),
        )
        for ((line, patterns) in rules) if (patterns.any { Regex(it).matches(t) }) return line
        return null
    }

    /**
     * "call mummy", "video call papa on whatsapp", "mummy ko call karo", "पापा को फ़ोन लगाओ":
     * a call to one person, with the name as the user wrote it.
     */
    private fun call(t: String, task: String): String? {
        val whatsapp = Regex("""\s+(?:on|par|pe|पर|पे) (?:whatsapp|व्हाट्सएप|वॉट्सऐप)$""")
        val onWhatsapp = whatsapp.containsMatchIn(t)
        val s = whatsapp.replace(t, "")
        val video = """(?:video ?call|vc|वीडियो कॉल)"""
        val voice = """(?:call|phone|fone|ring|dial|कॉल|फोन|फ़ोन)"""
        val please = """(?:karo|kar do|kardo|lagao|laga do|kijiye|karna|milao|laga dyo|kar dyo|mila dyo|lagao ni|karo ni|करो|कर दो|लगाओ|लगा दो|कीजिए|मिलाओ|लगा दयो|कर दयो|मिला दयो|लगाओ नी|करो नी|लगा दीजो|कर दीजो)"""
        // "Mummy ko" in Hindi is "mummy ne" (or "nai") in Marwari.
        val to = """(?:ko|ne|nai|को|ने|नै)"""
        val patterns = listOf(
            Regex("""^$video (.+)$""") to true,
            Regex("""^(?:call|phone|ring|dial) (.+)$""") to false,
            Regex("""^(.+?) $to $video $please$""") to true,
            Regex("""^(.+?) $to $voice $please$""") to false,
        )
        for ((rx, isVideo) in patterns) {
            val name = rx.find(s)?.groupValues?.get(1)?.trim() ?: continue
            val compound = Regex("""\b(?:and|then|and say|to say|aur|or|और|फिर)\b|,""").containsMatchIn(name)
            if (compound || name.isEmpty() || name.split(' ').size > 4) return null
            // The name as the user wrote it, keeping their capitals.
            val start = task.lowercase().indexOf(name)
            val shown = if (start >= 0) task.substring(start, start + name.length) else name
            val via = if (onWhatsapp && !isVideo) " whatsapp" else ""
            return (if (isVideo) "video call" else "call") + " \"$shown\"" + via
        }
        return null
    }
}
