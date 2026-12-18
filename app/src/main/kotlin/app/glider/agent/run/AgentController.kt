package app.glider.agent.run

import app.glider.agent.voice.SpeechInput
import app.glider.agent.people.Contacts
import app.glider.agent.people.AppChoice
import app.glider.agent.voice.SpokenLanguage
import android.os.SystemClock
import android.util.Log
import app.glider.agent.BuildConfig
import app.glider.agent.GliderApp
import app.glider.agent.access.AndroidDevice
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.overlay.FinishInfo
import app.glider.agent.settings.CheckerChoice
import app.glider.agent.local.LocalModel
import app.glider.agent.local.ModelStore
import app.glider.agent.local.OnDeviceEngine
import app.glider.agent.local.OnDeviceProvider
import app.glider.agent.settings.SettingsStore
import app.glider.agent.settings.TalkBack
import app.glider.core.agent.AgentEvent
import app.glider.core.agent.ChatJudge
import app.glider.core.agent.Judge
import app.glider.core.agent.Outcome
import app.glider.core.agent.Planner
import app.glider.core.agent.PlannerConfig
import app.glider.core.agent.PromptStyle
import app.glider.core.llm.Http
import app.glider.core.llm.JevJudge
import app.glider.core.llm.LlmException
import app.glider.core.llm.LlmProvider
import app.glider.core.llm.ProviderConfig
import app.glider.core.llm.ProviderFactory
import app.glider.core.llm.ProviderKind
import app.glider.core.llm.ScriptedProvider
import app.glider.core.safety.SafetyGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Starts, tracks and stops one task at a time, and keeps its readable record. */
object AgentController {
    data class State(
        val running: Boolean = false,
        val task: String = "",
        val status: String = "Ready",
        val step: Int = 0,
        val taskId: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    @Volatile private var stopReason: String? = null

    /** Whether the running task talks back (see [TalkBack]). */
    @Volatile var speaking = false
        private set
    @Volatile private var startedAt = 0L

    /** The task was spoken, and whether the phrasebook understood it. */
    private var spoken = false
    private var understood = false

    // The record of the task that is running.
    private var taskId = 0L
    private var model = ""
    private val steps = mutableListOf<Step>()
    private val log = mutableListOf<String>()
    private var lastStepAt = 0L
    private var lastApp = ""

    /** Debug builds: every event with milliseconds since the user started the task (logcat tag GliderTiming). */
    private fun timing(what: String) {
        if (BuildConfig.DEBUG) Log.d("GliderTiming", "+${SystemClock.uptimeMillis() - startedAt} ms $what")
    }

    /**
     * Opens the connection to the model's server while the user is still typing or talking, so
     * the first request does not pay for DNS and TLS. Sends no key and no data.
     */
    fun prewarm() {
        val settings = GliderApp.settings
        // Contact names help the speech recognizer (as hints) and calls by name: read them early.
        scope.launch(Dispatchers.IO) { runCatching { Contacts.all(GliderApp.instance) } }
        val cfg = settings.providerConfig()
        if (cfg.kind == ProviderKind.DEMO) return
        if (cfg.kind == ProviderKind.ON_DEVICE) return OnDeviceEngine.prepare(GliderApp.instance, LocalModel.of(cfg.model))
        runCatching { ProviderFactory.create(cfg).warmUp() }
        jevEndpoint(settings.checker)?.let { Http.warm(it.baseUrl) }
    }

    private fun jevEndpoint(c: CheckerChoice) = when (c) {
        CheckerChoice.JEV_OPENROUTER -> JevJudge.Endpoint.OPENROUTER
        CheckerChoice.JEV_TYPESAFE -> JevJudge.Endpoint.TYPESAFE
        CheckerChoice.FAST_MODEL -> null
    }

    /** The judge for this task, or an error to show. Demo stays offline: no judge. */
    private fun judgeFor(settings: SettingsStore, cfg: ProviderConfig): Pair<Judge?, String?> {
        if (cfg.kind.offline) return null to null
        val endpoint = jevEndpoint(settings.checker)
            ?: return ProviderFactory.doneChecker(cfg)?.let { ChatJudge(it) } to null
        val key = when (endpoint) {
            JevJudge.Endpoint.OPENROUTER -> settings.apiKey(ProviderKind.OPENROUTER)
            JevJudge.Endpoint.TYPESAFE -> settings.secret("typesafe")
        } ?: return null to "Add your ${endpoint.title} key for Jev in Glider first."
        val jev = JevJudge(key, endpoint, model = settings.jevModel.ifBlank { endpoint.defaultModel })
        if (!settings.consented(jev.host)) return null to "Open Glider and allow sending on-screen text to ${jev.host} first."
        return jev to null
    }

    /**
     * Starts [task] as soon as Glider's own screens are out of the way; returns an error to show
     * instead, or null. [byVoice]: the user spoke it, so Glider answers by voice too (by default).
     */
    fun start(task: String, byVoice: Boolean = false): String? {
        val settings = GliderApp.settings
        val cfg = settings.providerConfig()
        // Developer self-test with Demo: "selftest" (instant scripted model) or "selftest realistic".
        val words = task.trim().lowercase().split(Regex("\\s+"))
        if (cfg.kind == ProviderKind.DEMO && words.firstOrNull() == "selftest") {
            if ("question" in words || "ask" in words) {
                return launch("Self-test: a question", ScriptedProvider.selfTestQuestion(), null, "Self-test (offline)", byVoice)
            }
            return startSelfTest("realistic" in words, byVoice)
        }
        if (cfg.kind == ProviderKind.ON_DEVICE) {
            val model = LocalModel.of(cfg.model)
            if (!ModelStore.isReady(model)) return "Download ${model.title} first, in Settings › Model."
            // A small model on the phone: the compact prompt, fewer lines per step, no done check.
            return launch(
                task.trim(), OnDeviceProvider(GliderApp.instance, model), null, "${model.title} (on this phone)", byVoice,
                PlannerConfig(maxTurns = settings.maxTurns, maxActionsPerTurn = 3, promptStyle = PromptStyle.COMPACT, doneNeedsAction = true),
            )
        }
        val provider = try {
            ProviderFactory.create(cfg)
        } catch (e: LlmException) {
            return e.message
        }
        if (!cfg.kind.offline && !settings.consented(provider.host)) {
            return "Allow sending your screen to ${provider.host} first, in Settings › What leaves your phone."
        }
        val (judge, error) = judgeFor(settings, cfg)
        if (error != null) return error
        return launch(task.trim(), provider, judge, Names.model(cfg.model.ifBlank { cfg.kind.defaultModel }, cfg.kind), byVoice)
    }

    /**
     * The offline self-test, whatever model is chosen: open, element tap, typing, back, a
     * confirmation and the done check. [realistic] adds a 1.2 s planner and a 0.4 s check.
     */
    fun startSelfTest(realistic: Boolean = false, byVoice: Boolean = false): String? = launch(
        "Self-test",
        ScriptedProvider.selfTest(firstWordMs = if (realistic) 1_200 else 0),
        ChatJudge(ScriptedProvider.selfTestDoneCheck(firstWordMs = if (realistic) 400 else 0)),
        "Self-test (offline)",
        byVoice,
    )

    private fun launch(
        task: String,
        provider: LlmProvider,
        judge: Judge?,
        modelName: String,
        byVoice: Boolean = false,
        plannerConfig: PlannerConfig? = null,
    ): String? {
        if (_state.value.running) return "Glider is already working on a task."
        if (task.isEmpty()) return "Tell Glider what to do first."
        val service = GliderAccessibilityService.instance.value
            ?: return "Turn on Glider in Accessibility settings first."
        val settings = GliderApp.settings

        stopReason = null
        startedAt = SystemClock.uptimeMillis()
        taskId = System.currentTimeMillis()
        model = modelName
        steps.clear()
        log.clear()
        lastStepAt = startedAt
        lastApp = ""
        _state.value = State(running = true, task = task, status = "Starting", step = 0, taskId = taskId)
        speaking = when (settings.talkBack) {
            TalkBack.ALWAYS -> true
            TalkBack.WHEN_SPOKEN -> byVoice
            TalkBack.OFF -> false
        }
        if (speaking) GliderApp.voice.speak("On it.")
        note("Task: $task [${provider.displayName}" + (judge?.let { ", checks: ${it.displayName}" } ?: "") + "]")

        val gate = SafetyGate(
            ownPackage = service.packageName,
            askBeforeMessages = settings.askBeforeMessages,
            askBeforeCalls = settings.askBeforeCalls,
            apps = AppChoice.access(service, settings),
        )
        val config = (plannerConfig ?: PlannerConfig(maxTurns = settings.maxTurns)).copy(
            replyLanguage = SpokenLanguage.of(settings.speechLanguage)?.english,
            callVia = settings.callVia,
            messageVia = settings.messageVia,
            phrases = settings.phrases,
            askNearMatches = byVoice,
        )
        val heard = if (byVoice) SpeechInput.guessesFor(task) else emptyList()
        spoken = byVoice
        understood = false
        job = scope.launch {
            service.overlay.showRun(task)
            service.awaitOwnWindowsGone()
            val device = AndroidDevice(service)
            val planner = Planner(provider, device, gate, config, onEvent = ::onEvent, judge = judge)
            val outcome = try {
                planner.run(task, heard)
            } catch (e: CancellationException) {
                Outcome.Stopped(stopReason ?: "You stopped the task.")
            } catch (e: Exception) {
                Log.e("Glider", "task failed", e)
                Outcome.Failed(e.message ?: e.javaClass.simpleName)
            }
            finish(outcome, service)
        }
        return null
    }

    fun stop(reason: String) {
        val j = job ?: return
        if (!j.isActive) return
        stopReason = reason
        GliderApp.voice.stop()
        j.cancel()
        // The cancelled coroutine cannot reach finish(); report here.
        GliderAccessibilityService.instance.value?.let { finish(Outcome.Stopped(reason), it) }
    }

    private fun finish(outcome: Outcome, service: GliderAccessibilityService) {
        if (!_state.value.running) return
        val (status, title) = when (outcome) {
            is Outcome.Done -> TaskStatus.DONE to "Done"
            is Outcome.Stopped -> TaskStatus.STOPPED to "Stopped"
            is Outcome.Failed -> TaskStatus.FAILED to "Couldn’t finish"
        }
        val message = StepWords.outcome(outcome.message)
        when (status) {
            TaskStatus.DONE -> if (steps.lastOrNull()?.kind != StepKind.CHECK) step(StepKind.CHECK, "Finished", message)
            TaskStatus.STOPPED -> step(StepKind.STOP, "Stopped", message)
            else -> step(StepKind.FAIL, "Couldn’t finish", message)
        }
        note("Result: $message")
        timing("finished: $message")
        val duration = SystemClock.uptimeMillis() - startedAt
        val task = _state.value.task
        GliderApp.history.save(TaskRecord(taskId, task, model, duration, status, message, steps.toList(), log.toList()))
        // A spoken sentence the phrasebook did not know: keep it (on the phone) for the family to teach.
        if (spoken && !understood && GliderApp.settings.phrases.isNotEmpty()) {
            GliderApp.settings.noteUnknown(task, if (status == TaskStatus.DONE) message else "$title: $message")
        }
        _state.value = State(running = false, task = task, status = "Ready", step = 0, taskId = taskId)
        service.overlay.finish(FinishInfo(status, title, message, taskId, duration))
        // Say how it ended, unless the user stopped it themselves.
        if (speaking && stopReason == null) {
            GliderApp.voice.speak(if (status == TaskStatus.FAILED) "I couldn’t finish. $message" else message)
        }
        speaking = false
    }

    private fun step(kind: StepKind, title: String, detail: String, ms: Long? = null) {
        val now = SystemClock.uptimeMillis()
        steps += Step(kind, title, detail, ms ?: (now - lastStepAt))
        lastStepAt = now
    }

    private fun onEvent(e: AgentEvent) {
        if (e !is AgentEvent.Planning) timing(e.toString().take(160))
        val overlay = GliderAccessibilityService.instance.value?.overlay
        val s = _state.value
        when (e) {
            is AgentEvent.Status -> {
                _state.value = s.copy(status = e.text)
                overlay?.status(e.text, s.step + 1)
            }
            is AgentEvent.Observed -> {
                note("Turn ${e.turn}: saw ${e.app}, ${e.elements} elements in ${e.ms} ms" + if (e.secure) " (screenshot blocked)" else "")
                if (e.app != lastApp) {
                    lastApp = e.app
                    val detail = "${e.elements} buttons and fields" + if (e.secure) " · this app hides its screen" else ""
                    step(StepKind.LOOK, StepWords.looked(e.app), detail)
                }
            }
            is AgentEvent.FirstText -> note("  first words after ${e.ms} ms")
            is AgentEvent.Understood -> {
                note("  phrasebook: \"${e.said}\" means \"${e.meaning}\"")
                step(StepKind.SAY, "Understood from the phrasebook", "“${e.said}” → ${e.meaning}")
                overlay?.status("Understood: ${e.meaning.take(40)}", s.step + 1)
                GliderApp.settings.recordPhraseUse(e.said, e.meaning)
                understood = true
            }
            is AgentEvent.Learned -> {
                note("  learned: \"${e.said}\" also means \"${e.meaning}\"")
                GliderApp.settings.learnPhrase(e.said, e.meaning)
            }
            is AgentEvent.Acted -> {
                val line = StepWords.redact(e.line, e.target)
                note("  ${if (e.ok) "ok" else "failed"}: $line" + (if (e.detail.isNotEmpty()) " (${e.detail})" else "") + " ${e.ms} ms")
                val st = StepWords.action(e.line, e.target, e.ok, e.detail, SystemClock.uptimeMillis() - lastStepAt)
                step(st.kind, st.title, st.detail)
                if (e.ok) _state.value = _state.value.copy(step = _state.value.step + 1)
            }
            is AgentEvent.Asked -> {
                note("  asked: ${e.question} -> ${if (e.approved) "allowed" else "declined"}")
                step(StepKind.ASK, if (e.approved) "You allowed it" else "You said no", StepWords.asked(e.question))
            }
            is AgentEvent.Denied -> {
                note("  refused: ${e.line} (${e.reason})")
                step(StepKind.REFUSED, "Glider refused a step", e.reason.replaceFirstChar { it.uppercase() } + ".")
            }
            is AgentEvent.Said -> {
                note("  said: ${e.text}")
                step(StepKind.SAY, "Glider said", e.text)
            }
            is AgentEvent.Questioned -> {
                note("  asked the user: ${e.question} -> ${e.answer ?: "no answer"}")
                step(StepKind.QUESTION, "Glider asked", e.question + (e.answer?.let { " · You said “$it”" } ?: " · No answer"))
            }
            is AgentEvent.Error -> note("  error: ${e.message}")
            is AgentEvent.DoneCheck -> {
                note("  done check: ${if (e.done) "done" else "not yet"} (${e.ms} ms)")
                if (e.done) step(StepKind.CHECK, "Checked that it’s done", "", e.ms)
            }
            is AgentEvent.RiskCheck -> note("  safety check: ${e.risk?.name?.lowercase() ?: "nothing risky"} (${e.ms} ms)")
            is AgentEvent.Planning -> if (BuildConfig.DEBUG) {
                Log.d("Glider", "turn ${e.turn} context (${e.imageBytes} image bytes):\n${e.context}")
            }
            is AgentEvent.Line, is AgentEvent.Finished -> Unit
        }
    }

    private fun note(line: String) {
        val ms = SystemClock.uptimeMillis() - startedAt
        log += "+%5.1f s  %s".format(ms / 1000.0, line)
        if (log.size > 400) log.removeAt(0)
    }
}

/** Plain names for models and providers. */
object Names {
    private val UPPER = setOf("gpt", "ai", "lm", "llm", "ui")

    /** "claude-haiku-5-5" → "Claude Haiku 5.5", "anthropic/claude-opus-5.5" → "Claude Opus 5.5". */
    fun model(id: String, kind: ProviderKind? = null): String {
        if (kind == ProviderKind.DEMO) return "Demo (offline)"
        if (kind == ProviderKind.ON_DEVICE) return LocalModel.of(id).title
        val bare = id.substringAfterLast('/').trim()
        if (bare.isEmpty()) return kind?.title ?: "your model"
        val words = mutableListOf<String>()
        for (part in bare.split('-', '_', ' ')) {
            if (part.isEmpty()) continue
            val last = words.lastOrNull()
            if (part.all { it.isDigit() } && last != null && last.any { it.isDigit() } && last.all { it.isDigit() || it == '.' }) {
                words[words.size - 1] = "$last.$part"
            } else {
                words += if (part.lowercase() in UPPER) part.uppercase() else part.replaceFirstChar { it.uppercase() }
            }
        }
        return words.joinToString(" ")
    }
}
