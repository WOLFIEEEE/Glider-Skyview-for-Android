package app.glider.agent.access

import app.glider.core.commands.MessageVia
import app.glider.core.commands.Contact
import app.glider.core.commands.CallVia
import app.glider.agent.people.Contacts
import app.glider.agent.people.Calls
import android.content.Context
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect as ARect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import app.glider.core.agent.Device
import app.glider.core.agent.ExecResult
import app.glider.core.commands.Command
import app.glider.core.commands.Direction
import app.glider.core.commands.GlobalAction
import app.glider.core.commands.Target
import app.glider.agent.overlay.ConfirmInfo
import app.glider.agent.run.Conversation
import app.glider.agent.run.AgentController
import app.glider.agent.GliderApp
import app.glider.agent.run.StepWords
import app.glider.core.safety.Risk
import app.glider.core.safety.Verdict
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The planner's [Device] on a real phone, through [GliderAccessibilityService]. */
class AndroidDevice(
    private val service: GliderAccessibilityService,
    private val startedAt: Long = SystemClock.uptimeMillis(),
) : Device {
    private val reader = ScreenReader(service)
    private var last: Snapshot? = null

    /** Set after open and global actions: the next screen is a different window, so wait for it. */
    private var awaitingWindowSince = 0L

    /** When the last action started (uptime ms): screen events after it are its reaction. */
    private var actionStartedAt = 0L

    /** After open and home: the app that has to be in front before the next screenshot. */
    private var expectedPackage: String? = null

    /** After opening a link: the app in front before, which has to give way. */
    private var leavingPackage: String? = null

    override suspend fun observe(): Observation {
        var snap = withContext(Dispatchers.Default) { reader.read() }
        // An app that is still starting shows no controls and no package yet: look again shortly.
        var retries = 0
        while ((snap.obs.elements.isEmpty() || snap.obs.packageName.isBlank()) && retries < 3) {
            delay(250)
            snap = withContext(Dispatchers.Default) { reader.read() }
            retries++
        }
        last = snap
        return snap.obs
    }

    /** The last text Glider typed in this task (never a password), shown when it asks before sending. */
    private var lastTyped: String? = null

    override suspend fun confirm(ask: Verdict.Confirm): Boolean {
        val app = last?.obs?.appLabel?.ifBlank { null } ?: "this app"
        val info = ConfirmWords.of(ask, app, lastTyped)
        if (AgentController.speaking) GliderApp.voice.speak(info.title)
        return service.overlay.confirm(info)
    }

    override suspend fun say(text: String) {
        service.overlay.say(text)
        if (AgentController.speaking) GliderApp.voice.speak(text)
    }

    /** Says and shows Glider's question on the listening screen and waits for the spoken or typed answer. */
    override suspend fun ask(question: String): String? {
        val answer = Conversation.ask(service, question, speak = AgentController.speaking)
        service.awaitOwnWindowsGone() // the next screenshot shows the app, not the question
        // Touches so far were the user answering Glider, not taking over the phone.
        touchesHandledUntil = SystemClock.uptimeMillis()
        return answer
    }

    /**
     * Moves on as soon as the screen reacts (Freefall's settle): first wait for a reaction to the
     * last action (a new window after open, back or home; any change otherwise), then for 150 ms
     * without changes, at most 700 ms more so animations and tickers cannot hold a turn.
     */
    override suspend fun settle(maxMs: Long): Boolean {
        val since = awaitingWindowSince
        awaitingWindowSince = 0
        val expected = expectedPackage
        val leaving = leavingPackage
        expectedPackage = null
        leavingPackage = null
        val acted = actionStartedAt
        val reactBy = SystemClock.uptimeMillis() + if (since > 0) maxOf(maxMs, 2_500) else maxMs
        var reacted = false
        while (SystemClock.uptimeMillis() < reactBy) {
            reacted = when {
                // Another app's window events (the launcher letting go) come first: wait for the app itself.
                expected != null -> foregroundPackage() == expected
                leaving != null -> foregroundPackage().let { it != null && it != leaving }
                since > 0 -> service.lastWindowChangeAt.get() >= since
                else -> service.lastEventAt.get() >= acted
            }
            if (reacted) break
            delay(25)
        }
        if (!reacted) return false
        val calmBy = SystemClock.uptimeMillis() + 700
        while (SystemClock.uptimeMillis() < calmBy && SystemClock.uptimeMillis() - service.lastEventAt.get() < 150) {
            delay(25)
        }
        return true
    }

    /** Touches up to this time (uptime ms) were the user talking to Glider, such as answering a question. */
    @Volatile private var touchesHandledUntil = 0L

    override fun takeover(): String? {
        val touched = service.overlay.lastOutsideTouch
        if (touched <= startedAt || touched <= touchesHandledUntil) return null
        if (touched <= service.ownGestureUntil) return null
        if (service.overlay.isOwnInteraction(touched)) return null
        return "You touched the screen, so Glider stopped."
    }

    override fun isAppName(name: String): Boolean = Apps.find(service, name) != null

    override suspend fun contacts(): List<Contact>? = withContext(Dispatchers.IO) { Contacts.all(service) }

    private fun isLink(what: String) =
        Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(what) || Regex("""^[\w-]+(\.[\w-]+)+(/\S*)?$""").matches(what)

    private fun foregroundPackage(): String? =
        runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()

    override suspend fun execute(cmd: Command.Acting, target: Element?, obs: Observation): ExecResult {
        val snap = last ?: return ExecResult.fail("no screen yet")
        actionStartedAt = SystemClock.uptimeMillis()
        if (cmd is Command.Open || cmd is Command.Global || cmd is Command.Call || cmd is Command.Message) awaitingWindowSince = actionStartedAt
        expectedPackage = when {
            cmd is Command.Open && !isLink(cmd.target) -> Apps.find(service, cmd.target)?.packageName
            cmd is Command.Global && cmd.action == GlobalAction.HOME -> Apps.home(service)
            else -> null
        }
        leavingPackage = if (cmd is Command.Open && isLink(cmd.target)) snap.obs.packageName.ifBlank { null } else null
        service.markOwnAction()
        try {
            return perform(cmd, target, snap)
        } finally {
            service.markOwnAction()
        }
    }

    private suspend fun perform(cmd: Command.Acting, target: Element?, snap: Snapshot): ExecResult {
        return when (cmd) {
            is Command.Tap -> tap(cmd.at, target, snap, long = false, double = false)
            is Command.LongPress -> tap(cmd.at, target, snap, long = true, double = false)
            is Command.DoubleTap -> tap(cmd.at, target, snap, long = false, double = true)
            is Command.Swipe -> {
                val (x1, y1) = toScreen(snap, cmd.x1, cmd.y1)
                val (x2, y2) = toScreen(snap, cmd.x2, cmd.y2)
                service.overlay.showTouch(x1, y1)
                ok(service.gesture(service.stroke(x1, y1, x2, y2, 0, cmd.durationMs)), "the swipe was cancelled")
            }
            is Command.Scroll -> scroll(cmd.direction, target, snap)
            is Command.Type -> type(cmd.text, target, snap).also {
                if (it.ok && target?.password != true) lastTyped = cmd.text
            }
            is Command.Clear -> {
                val node = node(target, snap) ?: return ExecResult.fail("stale_target: the screen changed")
                ok(setText(node, ""), "this field cannot be cleared")
            }
            is Command.Enter -> enter()
            is Command.Global -> ok(service.performGlobalAction(globalOf(cmd.action)), "Android refused ${cmd.action.name.lowercase()}")
            is Command.Open -> open(cmd.target)
            is Command.Call -> {
                val who = cmd.contact ?: return ExecResult.fail("no contact chosen")
                Calls.call(service, who, cmd.video, cmd.via ?: CallVia.PHONE)
            }
            is Command.Device -> PhoneControls.run(service, cmd.action)
            is Command.Message -> {
                val who = cmd.contact ?: return ExecResult.fail("no contact chosen")
                Calls.message(service, who, cmd.text, cmd.via ?: MessageVia.WHATSAPP)
            }
        }
    }

    private fun ok(success: Boolean, why: String) = if (success) ExecResult.OK else ExecResult.fail(why)

    private fun toScreen(snap: Snapshot, x: Int, y: Int): Pair<Float, Float> =
        (x / snap.scale) to (y / snap.scale)

    /** The live node for an element, or null when it moved or vanished since the screenshot. */
    private fun node(target: Element?, snap: Snapshot): AccessibilityNodeInfo? {
        target ?: return null
        val node = snap.nodes[target.id] ?: return null
        if (!node.refresh() || !node.isVisibleToUser) return null
        val was = snap.screenBounds[target.id] ?: return node
        val now = ARect().also { node.getBoundsInScreen(it) }
        val moved = abs(now.centerX() - was.centerX()) > 24 || abs(now.centerY() - was.centerY()) > 24
        return if (moved) null else node
    }

    private suspend fun tap(at: Target, target: Element?, snap: Snapshot, long: Boolean, double: Boolean): ExecResult {
        if (at is Target.Ref) {
            val node = node(target, snap) ?: return ExecResult.fail("stale_target: #${at.id} moved or is gone; use the new list")
            val b = ARect().also { node.getBoundsInScreen(it) }
            service.overlay.showTouch(b.exactCenterX(), b.exactCenterY())
            if (!double) {
                val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                val actor = generateSequence(node) { it.parent }.take(4).firstOrNull {
                    if (long) it.isLongClickable else it.isClickable
                }
                if (actor != null && actor.isEnabled && actor.performAction(action)) return ExecResult.OK
            }
            return gestureTap(b.exactCenterX(), b.exactCenterY(), long, double)
        }
        val p = at as Target.Point
        val (x, y) = toScreen(snap, p.x, p.y)
        service.overlay.showTouch(x, y)
        return gestureTap(x, y, long, double)
    }

    private suspend fun gestureTap(x: Float, y: Float, long: Boolean, double: Boolean): ExecResult {
        val done = when {
            double -> service.gesture(service.stroke(x, y, x, y, 0, 40), service.stroke(x, y, x, y, 140, 40))
            long -> service.gesture(service.stroke(x, y, x, y, 0, 650))
            else -> service.gesture(service.stroke(x, y, x, y, 0, 50))
        }
        return ok(done, "the tap was cancelled")
    }

    private suspend fun scroll(dir: Direction, target: Element?, snap: Snapshot): ExecResult {
        val node = node(target, snap) ?: run {
            // The largest scrollable thing on screen.
            snap.obs.elements.filter { it.scrollable }.maxByOrNull { it.bounds.area }?.let { snap.nodes[it.id] }
                ?.takeIf { it.refresh() }
        }
        if (node != null) {
            val directional = when (dir) {
                Direction.DOWN -> AccessibilityAction.ACTION_SCROLL_DOWN
                Direction.UP -> AccessibilityAction.ACTION_SCROLL_UP
                Direction.LEFT -> AccessibilityAction.ACTION_SCROLL_LEFT
                Direction.RIGHT -> AccessibilityAction.ACTION_SCROLL_RIGHT
            }
            if (node.actionList.any { it.id == directional.id } && node.performAction(directional.id)) return ExecResult.OK
            val fallback = if (dir == Direction.DOWN || dir == Direction.RIGHT) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (node.performAction(fallback)) return ExecResult.OK
        }
        // A finger swipe through the middle of the screen: content moves opposite to the finger.
        val w = snap.screenWidth.toFloat()
        val h = snap.screenHeight.toFloat()
        val s = when (dir) {
            Direction.DOWN -> service.stroke(w / 2, h * 0.72f, w / 2, h * 0.32f, 0, 300)
            Direction.UP -> service.stroke(w / 2, h * 0.32f, w / 2, h * 0.72f, 0, 300)
            Direction.LEFT -> service.stroke(w * 0.25f, h / 2, w * 0.8f, h / 2, 0, 300)
            Direction.RIGHT -> service.stroke(w * 0.8f, h / 2, w * 0.25f, h / 2, 0, 300)
        }
        return ok(service.gesture(s), "nothing here scrolls")
    }

    private suspend fun type(text: String, target: Element?, snap: Snapshot): ExecResult {
        var node = if (target != null) node(target, snap) ?: return ExecResult.fail("stale_target: the field moved or is gone") else focusedInput()
        node ?: return ExecResult.fail("no field is focused; use type #N \"text\"")
        if (!node.isEditable) {
            // A search icon or a row that turns into a field when tapped.
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(350)
            node = focusedInput() ?: return ExecResult.fail("#${target?.id ?: "?"} is not a text field")
        }
        if (!node.isFocused) {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (!setText(node, text)) return ExecResult.fail("this field did not accept text")
        node.performAction(
            AccessibilityNodeInfo.ACTION_SET_SELECTION,
            Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
            },
        )
        return ExecResult.OK
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean =
        node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )

    private fun focusedInput(): AccessibilityNodeInfo? =
        runCatching { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()

    private fun enter(): ExecResult {
        val node = focusedInput() ?: return ExecResult.fail("no field is focused")
        val id = AccessibilityAction.ACTION_IME_ENTER.id
        if (node.actionList.none { it.id == id }) return ExecResult.fail("this field has no keyboard action; tap the button instead")
        return ok(node.performAction(id), "the keyboard action failed")
    }

    private fun globalOf(a: GlobalAction) = when (a) {
        GlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
        GlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
        GlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
        GlobalAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        GlobalAction.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
    }

    private fun open(what: String): ExecResult {
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(what)?.groupValues?.get(1)?.lowercase()
        val bareDomain = scheme == null && Regex("""^[\w-]+(\.[\w-]+)+(/\S*)?$""").matches(what)
        val intent = when {
            scheme == "tel" -> Intent(Intent.ACTION_DIAL, Uri.parse(what)) // dial only: the user presses call
            scheme != null -> Intent(Intent.ACTION_VIEW, Uri.parse(what))
            bareDomain -> Intent(Intent.ACTION_VIEW, Uri.parse("https://$what"))
            else -> {
                val app = Apps.find(service, what)
                    ?: return ExecResult.fail("no app named \"$what\"; similar: ${Apps.closest(service, what).joinToString()}")
                service.packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: return ExecResult.fail("\"${app.label}\" cannot be opened")
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { service.startActivity(intent) }.fold(
            { ExecResult.OK },
            { ExecResult.fail("could not open \"$what\": ${it.message}") },
        )
    }
}

/** Launchable apps by their visible name. */
object Apps {
    data class App(val label: String, val packageName: String)

    @Volatile private var cache: Pair<Long, List<App>>? = null

    fun all(service: Context): List<App> {
        cache?.let { (at, list) -> if (SystemClock.uptimeMillis() - at < 60_000) return list }
        val pm = service.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != service.packageName }
            .distinctBy { it.packageName }
        cache = SystemClock.uptimeMillis() to list
        return list
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** The home screen's package (the launcher). */
    fun home(service: Context): String? = runCatching {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        service.packageManager.resolveActivity(i, 0)?.activityInfo?.packageName
    }.getOrNull()

    fun find(service: Context, name: String): App? {
        val n = norm(name)
        if (n.isEmpty()) return null
        val apps = all(service)
        return apps.firstOrNull { norm(it.label) == n }
            ?: apps.firstOrNull { it.packageName.equals(name.trim(), ignoreCase = true) }
            ?: apps.filter { norm(it.label).startsWith(n) && n.length >= 3 }.minByOrNull { it.label.length }
    }

    fun closest(service: Context, name: String): List<String> {
        val n = norm(name)
        return all(service).sortedBy { distance(norm(it.label), n) }.take(4).map { it.label }
    }

    private fun distance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }
}

/** What the confirmation sheet says for each kind of risk, in plain words. */
object ConfirmWords {
    /** "Call Rahul Sharma?" from Glider's own call command: name the person and the app on the sheet. */
    private fun callInfo(question: String): ConfirmInfo? {
        val m = Regex("""^(Video call|Call) (.+?)( on WhatsApp)?\?$""").find(question) ?: return null
        val video = m.groupValues[1] == "Video call"
        val viaApp = if (video || m.groupValues[3].isNotEmpty()) "WhatsApp" else "Phone"
        return ConfirmInfo(
            viaApp, question, "Glider will", (if (video) "Video call " else "Call ") + m.groupValues[2] + if (viaApp == "WhatsApp") " on WhatsApp" else "",
            "Glider always asks before a call, unless you turned that off for calls you ask for.",
            if (video) "Video call" else "Call",
        )
    }

    fun of(ask: Verdict.Confirm, app: String, lastTyped: String?): ConfirmInfo {
        val action = StepWords.asked(ask.question)
        fun info(title: String, allow: String, reason: String, label: String? = "Glider will", preview: String? = action) =
            ConfirmInfo(app, title, label, preview, reason, allow)
        return when (ask.risk) {
            Risk.SEND -> if (!lastTyped.isNullOrBlank()) {
                info("Send this message?", "Send", "Glider always asks before it sends anything for you.", "Message", lastTyped.take(300))
            } else {
                info("Send or post this?", "Send", "Glider always asks before it sends or posts anything for you.")
            }
            Risk.DELETE -> info("Delete this?", "Delete", "Glider always asks before it deletes anything. It may not come back.")
            Risk.PAY -> info("Spend money?", "Continue", "Glider always asks before anything that can buy, pay or order.")
            Risk.CALL -> callInfo(ask.question) ?: info("Start a call or a text?", "Continue", "Glider always asks before it calls or texts anyone.")
            Risk.ACCOUNT -> info("Change your account?", "Continue", "Glider asks before signing in or out, or changing a password.")
            Risk.PERMISSION -> info("Allow this?", "Allow", "This grants a permission or accepts terms.")
            Risk.INSTALL -> info("Install or update an app?", "Continue", "Glider asks before it installs or updates anything.")
            Risk.SOCIAL -> info("Block, report or leave?", "Continue", "Other people can see this.")
            Risk.CREDENTIAL -> info("Type into a password field?", "Type it", "Glider never reads passwords, and asks before typing one.", null, null)
            Risk.MONEY_APP -> info("Continue in $app?", "Continue", "Glider always asks before acting in payment and banking apps.")
            Risk.LINE_BREAK -> info("Type text with a line break?", "Type it", "A line break can send a message in some apps.")
            Risk.SUBMIT -> info("Press Enter?", "Press Enter", "Enter can send or submit a form here.")
        }
    }
}
