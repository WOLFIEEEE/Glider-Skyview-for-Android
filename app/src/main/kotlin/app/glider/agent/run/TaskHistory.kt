package app.glider.agent.run

import app.glider.core.commands.DeviceAction
import app.glider.core.commands.CallVia
import android.content.Context
import app.glider.core.commands.Command
import app.glider.core.commands.CommandParser
import app.glider.core.commands.GlobalAction
import app.glider.core.screen.Element
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

enum class StepKind { LOOK, OPEN, TAP, TYPE, SCROLL, NAV, ASK, REFUSED, SAY, QUESTION, CHECK, STOP, FAIL }

/** One readable step of a task, as the Task steps screen shows it. */
data class Step(val kind: StepKind, val title: String, val detail: String, val ms: Long)

enum class TaskStatus { RUNNING, DONE, STOPPED, FAILED }

data class TaskRecord(
    val id: Long,
    val task: String,
    val model: String,
    val durationMs: Long,
    val status: TaskStatus,
    val message: String,
    val steps: List<Step>,
    /** Developer details: each event with its timing. Password text is never in here. */
    val log: List<String>,
) {
    val actions: Int get() = steps.count { it.kind in ACTION_KINDS }

    companion object {
        val ACTION_KINDS = setOf(StepKind.OPEN, StepKind.TAP, StepKind.TYPE, StepKind.SCROLL, StepKind.NAV)
    }
}

/** Recent tasks, kept in a file on this phone only (the last 30). */
class TaskHistory(context: Context) {
    private val file = File(context.filesDir, "history.json")
    private val _tasks = MutableStateFlow(load())
    val tasks: StateFlow<List<TaskRecord>> = _tasks

    fun get(id: Long): TaskRecord? = _tasks.value.firstOrNull { it.id == id }

    fun save(record: TaskRecord) {
        _tasks.value = (listOf(record) + _tasks.value.filter { it.id != record.id }).take(30)
        write()
    }

    fun clear() {
        _tasks.value = emptyList()
        file.delete()
    }

    private fun write() = runCatching {
        val json = buildJsonArray {
            _tasks.value.forEach { t ->
                addJsonObject {
                    put("id", t.id)
                    put("task", t.task)
                    put("model", t.model)
                    put("durationMs", t.durationMs)
                    put("status", t.status.name)
                    put("message", t.message)
                    putJsonArray("steps") {
                        t.steps.forEach { s ->
                            addJsonObject {
                                put("kind", s.kind.name)
                                put("title", s.title)
                                put("detail", s.detail)
                                put("ms", s.ms)
                            }
                        }
                    }
                    putJsonArray("log") { t.log.forEach { add(it) } }
                }
            }
        }
        val tmp = File(file.parentFile, "history.json.tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(file)
    }

    private fun load(): List<TaskRecord> = runCatching {
        if (!file.isFile) return emptyList()
        (Json.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
            fun num(k: String) = (o[k] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            TaskRecord(
                id = num("id"),
                task = str("task"),
                model = str("model"),
                durationMs = num("durationMs"),
                status = runCatching { TaskStatus.valueOf(str("status")) }.getOrDefault(TaskStatus.FAILED),
                message = str("message"),
                steps = (o["steps"] as? JsonArray).orEmpty().mapNotNull { se ->
                    val so = se as? JsonObject ?: return@mapNotNull null
                    fun sstr(k: String) = (so[k] as? JsonPrimitive)?.content.orEmpty()
                    Step(
                        runCatching { StepKind.valueOf(sstr("kind")) }.getOrDefault(StepKind.TAP),
                        sstr("title"), sstr("detail"), sstr("ms").toLongOrNull() ?: 0L,
                    )
                },
                log = (o["log"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            )
        }
    }.getOrDefault(emptyList())
}

/** Turns planner commands into the plain words people read in the step list. */
object StepWords {
    private val QUOTED = Regex("\"(?:[^\"\\\\]|\\\\.)*\"")

    /** "Looked at Settings"; a bare package name (no app label) reads as "the screen". */
    fun looked(app: String): String =
        if (app.isBlank() || (app.contains('.') && !app.contains(' '))) "Looked at the screen" else "Looked at $app"

    /** What an open command opens, in words: an app name, "the dialer with 5550100", "a web page". */
    fun openWhat(target: String): String {
        val t = target.trim()
        return when {
            t.startsWith("tel:", ignoreCase = true) -> "the dialer with ${t.substring(4)}"
            t.startsWith("sms:", ignoreCase = true) || t.startsWith("smsto:", ignoreCase = true) -> "a text to ${t.substringAfter(':')}"
            t.startsWith("mailto:", ignoreCase = true) -> "an email to ${t.substringAfter(':')}"
            t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true) ->
                "a web page on ${t.substringAfter("://").substringBefore('/')}"
            else -> t.take(50)
        }
    }

    /** The gate's question as a plain action: "Open tel:5550100?" -> "Open the dialer with 5550100". */
    fun asked(question: String): String {
        val q = question.removeSuffix("?")
        return if (q.startsWith("Open ")) "Open " + openWhat(q.removePrefix("Open ").trim('"', '“', '”')) else q
    }

    private val DECLINED = Regex("""^Stopped: you did not approve "(.*)"$""", RegexOption.DOT_MATCHES_ALL)

    /** The planner's ending, said for people: a declined ask names the action in plain words. */
    fun outcome(message: String): String =
        DECLINED.find(message)?.let { "You chose Stop task instead of: ${asked(it.groupValues[1])}." } ?: message

    /** The command line with any typed password text replaced, for logs. */
    fun redact(line: String, target: Element?): String =
        if (target?.password == true) QUOTED.replace(line, "\"••••\"") else line

    fun action(line: String, target: Element?, ok: Boolean, detail: String, ms: Long): Step {
        val cmd = (CommandParser.parse(line) as? CommandParser.Result.Ok)?.command
        val name = target?.label?.ifBlank { target.hint }?.take(40)?.takeIf { it.isNotBlank() }
        val quoted = name?.let { "“$it”" }
        val (kind, done, failed) = when (cmd) {
            is Command.Tap -> Triple(StepKind.TAP, quoted?.let { "Tapped $it" } ?: "Tapped the screen", "Couldn’t tap ${quoted ?: "there"}")
            is Command.LongPress -> Triple(StepKind.TAP, "Long-pressed ${quoted ?: "the screen"}", "Couldn’t long-press ${quoted ?: "there"}")
            is Command.DoubleTap -> Triple(StepKind.TAP, "Double-tapped ${quoted ?: "the screen"}", "Couldn’t double-tap ${quoted ?: "there"}")
            is Command.Swipe -> Triple(StepKind.SCROLL, "Swiped", "Couldn’t swipe")
            is Command.Scroll -> Triple(StepKind.SCROLL, "Scrolled ${cmd.direction.name.lowercase()}", "Couldn’t scroll")
            is Command.Type -> {
                val what = if (target?.password == true) "your password" else "“${cmd.text.replace('\n', ' ').take(60)}”"
                Triple(StepKind.TYPE, "Typed $what", "Couldn’t type ${if (target?.password == true) "the password" else "the text"}")
            }
            is Command.Clear -> Triple(StepKind.TYPE, "Cleared ${quoted ?: "a field"}", "Couldn’t clear ${quoted ?: "the field"}")
            is Command.Enter -> Triple(StepKind.TYPE, "Pressed Enter", "Couldn’t press Enter")
            is Command.Global -> when (cmd.action) {
                GlobalAction.BACK -> Triple(StepKind.NAV, "Went back", "Couldn’t go back")
                GlobalAction.HOME -> Triple(StepKind.NAV, "Went to the home screen", "Couldn’t go home")
                GlobalAction.RECENTS -> Triple(StepKind.NAV, "Opened recent apps", "Couldn’t open recent apps")
                GlobalAction.NOTIFICATIONS -> Triple(StepKind.NAV, "Opened notifications", "Couldn’t open notifications")
                GlobalAction.QUICK_SETTINGS -> Triple(StepKind.NAV, "Opened quick settings", "Couldn’t open quick settings")
            }
            is Command.Open -> openWhat(cmd.target).let { Triple(StepKind.OPEN, "Opened $it", "Couldn’t open $it") }
            is Command.Call -> {
                val who = cmd.contact?.name ?: cmd.name
                val how = if (cmd.video) "Video called" else "Called"
                Triple(StepKind.OPEN, "$how $who" + if (cmd.video || cmd.via == CallVia.WHATSAPP) " on WhatsApp" else "", "Couldn’t call $who")
            }
            is Command.Message -> (cmd.contact?.name ?: cmd.name).let { Triple(StepKind.TYPE, "Wrote to $it: “${cmd.text.take(50)}”", "Couldn’t write to $it") }
            is Command.Device -> when (cmd.action) {
                DeviceAction.VOLUME_UP -> Triple(StepKind.TAP, "Turned the volume up", "Couldn’t turn the volume up")
                DeviceAction.VOLUME_DOWN -> Triple(StepKind.TAP, "Turned the volume down", "Couldn’t turn the volume down")
                DeviceAction.TORCH_ON -> Triple(StepKind.TAP, "Turned on the torch", "Couldn’t turn on the torch")
                DeviceAction.TORCH_OFF -> Triple(StepKind.TAP, "Turned off the torch", "Couldn’t turn off the torch")
                DeviceAction.BRIGHTER -> Triple(StepKind.TAP, "Made the screen brighter", "Couldn’t change the brightness")
                DeviceAction.DIMMER -> Triple(StepKind.TAP, "Made the screen dimmer", "Couldn’t change the brightness")
            }
            else -> Triple(StepKind.TAP, line.take(60), "Couldn’t do: ${line.take(60)}")
        }
        return if (ok) Step(kind, done, "", ms) else Step(StepKind.FAIL, failed, plainReason(detail), ms)
    }

    /** The planner's failure detail, said for people. */
    fun plainReason(detail: String): String = when {
        detail.startsWith("stale_target") -> "The screen changed before Glider could tap; it looked again."
        detail.isBlank() -> ""
        else -> detail.replaceFirstChar { it.uppercase() }.removeSuffix(".") + "."
    }
}
