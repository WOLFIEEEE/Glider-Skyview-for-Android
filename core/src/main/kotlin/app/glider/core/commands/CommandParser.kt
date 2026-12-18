package app.glider.core.commands

import kotlin.math.roundToInt

/**
 * Parses one planner line into a [Command].
 *
 * The grammar is deliberately forgiving about what models tend to write
 * (bullets, backticks, `click` for `tap`, `(120, 450)` coordinates, smart
 * quotes) and strict about what it acts on: a line it cannot read is an
 * [Result.Error] reported back to the model, never a guess.
 */
object CommandParser {
    sealed interface Result {
        data class Ok(val command: Command) : Result
        data class Error(val line: String, val reason: String) : Result
        data object Skip : Result
    }

    const val MAX_WAIT_MS = 10_000L
    const val DEFAULT_SWIPE_MS = 300L

    private val BULLET = Regex("""^(?:[-*•>]\s+|\d{1,2}[.)]\s+)""")
    private val NUMBER = Regex("""-?\d+(?:\.\d+)?""")
    private val REF = Regex("""^#(\d{1,4})\b""")

    private data class Tok(val text: String, val quoted: Boolean)

    fun parse(raw: String): Result {
        val line = clean(raw) ?: return Result.Skip
        val toks = tokenize(line)
        if (toks.isEmpty()) return Result.Skip
        val (verb, rest) = verbOf(toks)
        fun err(reason: String) = Result.Error(line, reason)
        fun ok(c: Command) = Result.Ok(c)

        return when (verb) {
            "tap", "click", "press", "touch" ->
                target(rest)?.let { ok(Command.Tap(it, line)) } ?: err("tap needs #N or X Y")
            "long", "longpress", "longtap", "hold" ->
                target(rest)?.let { ok(Command.LongPress(it, line)) } ?: err("long needs #N or X Y")
            "double", "doubletap", "doubleclick" ->
                target(rest)?.let { ok(Command.DoubleTap(it, line)) } ?: err("double needs #N or X Y")
            "swipe", "drag" -> {
                val n = numbers(rest)
                if (n.size < 4) {
                    err("swipe needs X1 Y1 X2 Y2")
                } else {
                    val ms = (n.getOrNull(4) ?: DEFAULT_SWIPE_MS.toDouble()).toLong().coerceIn(50, 3_000)
                    ok(Command.Swipe(n[0].px(), n[1].px(), n[2].px(), n[3].px(), ms, line))
                }
            }
            "scroll" -> {
                val dir = rest.asSequence().filter { !it.quoted }.mapNotNull { direction(it.text) }.firstOrNull()
                if (dir == null) err("scroll needs up, down, left or right") else ok(Command.Scroll(dir, ref(rest), line))
            }
            "type", "input", "write" -> {
                val text = quotedOrRest(rest, dropRefs = true)
                if (text.isEmpty()) err("type needs \"text\"") else ok(Command.Type(text, ref(rest), line))
            }
            "clear" -> ref(rest)?.let { ok(Command.Clear(it, line)) } ?: err("clear needs #N")
            "enter", "submit", "return" -> ok(Command.Enter(line))
            "back" -> ok(Command.Global(GlobalAction.BACK, line))
            "home" -> ok(Command.Global(GlobalAction.HOME, line))
            "recents", "recent", "overview" -> ok(Command.Global(GlobalAction.RECENTS, line))
            "notifications", "notification" -> ok(Command.Global(GlobalAction.NOTIFICATIONS, line))
            "quicksettings" -> ok(Command.Global(GlobalAction.QUICK_SETTINGS, line))
            "open", "launch", "start" -> {
                val what = quotedOrRest(rest, dropRefs = false).trim().trimEnd('.')
                if (what.isEmpty()) err("open needs \"App name\" or a URL") else ok(Command.Open(what, line))
            }
            "wait", "sleep", "pause" -> {
                val first = rest.firstOrNull { !it.quoted }?.text.orEmpty().lowercase()
                val n = numbers(rest).firstOrNull() ?: 500.0
                val ms = if (first.endsWith("s") && !first.endsWith("ms")) n * 1000 else n
                ok(Command.Wait(ms.toLong().coerceIn(0, MAX_WAIT_MS), line))
            }
            "say", "tell", "reply" -> {
                val text = quotedOrRest(rest, dropRefs = false)
                if (text.isEmpty()) err("say needs \"text\"") else ok(Command.Say(text, line))
            }
            "ask", "question" -> {
                val text = quotedOrRest(rest, dropRefs = false)
                if (text.isEmpty()) err("ask needs \"question\"") else ok(Command.Ask(text, line))
            }
            "note" -> {
                val text = quotedOrRest(rest, dropRefs = false)
                if (text.isEmpty()) err("note needs \"text\"") else ok(Command.Note(text, line))
            }
            "done", "finish", "finished", "complete" -> ok(Command.Done(quotedOrRest(rest, dropRefs = false), line))
            "volume", "torch", "flashlight", "brightness" -> {
                val word = rest.firstOrNull { !it.quoted }?.text?.lowercase()?.trimEnd('.', ',')
                val action = when (verb) {
                    "volume" -> when (word) { "up" -> DeviceAction.VOLUME_UP; "down" -> DeviceAction.VOLUME_DOWN; else -> null }
                    "brightness" -> when (word) { "up" -> DeviceAction.BRIGHTER; "down" -> DeviceAction.DIMMER; else -> null }
                    else -> when (word) { "on" -> DeviceAction.TORCH_ON; "off" -> DeviceAction.TORCH_OFF; else -> null }
                }
                if (action == null) err("$verb needs ${if (verb == "volume" || verb == "brightness") "up or down" else "on or off"}") else ok(Command.Device(action, line))
            }
            "time" -> ok(Command.Tell(TellWhat.TIME, line))
            "date" -> ok(Command.Tell(TellWhat.DATE, line))
            "call", "phone", "dial", "videocall" -> {
                val name = rest.firstOrNull { it.quoted }?.text?.trim().orEmpty()
                val words = rest.filter { !it.quoted }.map { it.text.lowercase().trim(',', '.') }
                val via = when {
                    "whatsapp" in words -> CallVia.WHATSAPP
                    "phone" in words || "normal" in words -> CallVia.PHONE
                    else -> null
                }
                if (name.isEmpty()) err("call needs \"Name\"") else ok(Command.Call(name, verb == "videocall", via, line))
            }
            "message", "msg", "text", "sms", "whatsapp" -> {
                val quoted = rest.filter { it.quoted }.map { it.text.trim() }
                val words = rest.filter { !it.quoted }.map { it.text.lowercase().trim(',', '.') }
                val via = when {
                    verb == "whatsapp" || "whatsapp" in words -> MessageVia.WHATSAPP
                    verb == "sms" || "sms" in words -> MessageVia.SMS
                    else -> null
                }
                if (quoted.size < 2 || quoted[0].isEmpty()) {
                    err("message needs \"Name\" \"text\"")
                } else {
                    ok(Command.Message(quoted[0], quoted[1], via, line))
                }
            }
            else -> err("unknown command \"$verb\"")
        }
    }

    /** All lines of a reply, in order, skipping blank and fence lines. */
    fun parseAll(text: String): List<Result> =
        text.lines().map { parse(it) }.filter { it !is Result.Skip }

    private fun clean(raw: String): String? {
        var s = raw.replace('\r', ' ').trim()
        if (s.isEmpty() || s.startsWith("```")) return null
        s = s.replace('“', '"').replace('”', '"').replace('„', '"')
        s = BULLET.replace(s, "")
        s = s.trim('`').trim()
        return s.ifEmpty { null }
    }

    private fun tokenize(line: String): List<Tok> {
        val out = mutableListOf<Tok>()
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val sb = StringBuilder()
                    i++
                    var closed = false
                    while (i < line.length) {
                        val ch = line[i]
                        if (ch == '\\' && i + 1 < line.length) {
                            when (val nx = line[i + 1]) {
                                'n' -> sb.append('\n')
                                't' -> sb.append('\t')
                                '"' -> sb.append('"')
                                '\\' -> sb.append('\\')
                                else -> sb.append('\\').append(nx)
                            }
                            i += 2
                            continue
                        }
                        if (ch == '"') {
                            closed = true
                            i++
                            break
                        }
                        sb.append(ch)
                        i++
                    }
                    out += Tok(sb.toString(), quoted = true)
                    if (!closed) break
                }
                else -> {
                    val start = i
                    while (i < line.length && !line[i].isWhitespace() && line[i] != '"') i++
                    out += Tok(line.substring(start, i), quoted = false)
                }
            }
        }
        return out
    }

    /** The command word, merging two-word forms ("long press", "go back", "press enter"). */
    private fun verbOf(toks: List<Tok>): Pair<String, List<Tok>> {
        val first = toks[0].text.lowercase().trimEnd(':', ',')
        val second = toks.getOrNull(1)?.takeIf { !it.quoted }?.text?.lowercase()?.trimEnd('.', ',')
        val merged = when {
            first == "long" && second in setOf("press", "tap", "click") -> "long"
            first == "double" && second in setOf("tap", "click") -> "double"
            first == "quick" && second == "settings" -> "quicksettings"
            first == "video" && second in setOf("call", "calls") -> "videocall"
            first in setOf("go", "press", "key", "tap") &&
                second in setOf("back", "home", "enter", "recents", "return") -> second!!
            else -> null
        }
        return if (merged != null) merged to toks.drop(2) else first to toks.drop(1)
    }

    private fun ref(rest: List<Tok>): Int? =
        rest.asSequence().filter { !it.quoted }
            .mapNotNull { REF.find(it.text)?.groupValues?.get(1)?.toIntOrNull() }
            .firstOrNull()

    private fun numbers(rest: List<Tok>): List<Double> =
        rest.filter { !it.quoted && !it.text.startsWith("#") }
            .flatMap { t -> NUMBER.findAll(t.text).map { it.value.toDouble() }.toList() }

    private fun target(rest: List<Tok>): Target? {
        ref(rest)?.let { return Target.Ref(it) }
        val n = numbers(rest)
        return if (n.size >= 2) Target.Point(n[0].px(), n[1].px()) else null
    }

    private fun direction(word: String): Direction? = when (word.lowercase().trim(',', '.')) {
        "down", "forward" -> Direction.DOWN
        "up", "backward" -> Direction.UP
        "left" -> Direction.LEFT
        "right" -> Direction.RIGHT
        else -> null
    }

    private fun quotedOrRest(rest: List<Tok>, dropRefs: Boolean): String {
        rest.firstOrNull { it.quoted }?.let { return it.text }
        return rest.filter { !(dropRefs && REF.containsMatchIn(it.text)) }.joinToString(" ") { it.text }.trim()
    }

    private fun Double.px(): Int = roundToInt()
}

/** Turns streamed text chunks into complete lines as soon as each newline arrives. */
class LineSplitter {
    private val buf = StringBuilder()

    fun feed(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        buf.append(chunk)
        val out = mutableListOf<String>()
        while (true) {
            val nl = buf.indexOf("\n")
            if (nl < 0) break
            out += buf.substring(0, nl)
            buf.delete(0, nl + 1)
        }
        return out
    }

    /** The last line, which has no newline after it. */
    fun finish(): String? {
        val rest = buf.toString()
        buf.setLength(0)
        return rest.takeIf { it.isNotBlank() }
    }
}
