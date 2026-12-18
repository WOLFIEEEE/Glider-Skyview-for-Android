package app.glider.core.agent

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
    private var earlyDoneSentBack = false

    /** The user's answers to Glider's questions, trusted like the task. */
    private val answers = mutableListOf<Pair<String, String>>()

    /** What the user's own words asked for (see [TaskScope]); widened only by their answers. */
    private var scope = TaskScope.NONE

    suspend fun run(task: String): Outcome {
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
        scope = TaskScope.of(task)

        InstantCommands.match(task) { device.isAppName(it) }?.let { lines ->
            onEvent(AgentEvent.Status("Running \"${lines.joinToString("; ")}\""))
            val obs = device.observe()
            val turn = Turn(0, obs, null, task)
            for (line in lines) {
                try {
                    turn.handle(line)
                } catch (e: EndTurn) {
                    e.outcome?.let { return it }
                    val last = history.lastOrNull().orEmpty()
                    if (!last.startsWith("ok:")) return Outcome.Stopped(last.ifEmpty { "Stopped." })
                }
            }
            return Outcome.Done("Done: ${lines.joinToString("; ")}")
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
                text = Prompt.context(task, obs, n, config.maxTurns, history, notes, answers, config.promptStyle, config.replyLanguage),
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

        private suspend fun act(cmd: Command.Acting) {
            awaitCheck()
            if (acted >= config.maxActionsPerTurn) throw EndTurn()
            device.takeover()?.let { throw EndTurn(Outcome.Stopped(it)) }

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
            if (cmd is Command.Open || cmd is Command.Global || cmd is Command.Enter) throw EndTurn()
        }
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
        }
    }

    companion object {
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
                is Command.Global, is Command.Open -> null to null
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
        val open = Regex("""^(?:open|launch|start) (?:the )?(.+?)(?: app)?$""").find(t)
            // Hindi, in Latin letters or Devanagari: "YouTube kholo", "WhatsApp खोलो".
            ?: Regex("""^(.+?)(?: app)? (?:kholo|khol do|kholiye|kholna|खोलो|खोल दो|खोलिए|खोलना)$""").find(t)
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
}
