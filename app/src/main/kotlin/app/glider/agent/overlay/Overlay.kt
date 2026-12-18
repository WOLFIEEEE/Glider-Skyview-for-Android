package app.glider.agent.overlay

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import app.glider.agent.R
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.run.TaskStatus
import app.glider.agent.ui.CommandActivity
import app.glider.agent.ui.MainActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/** How a task ended, for the message Glider shows on top of the app. */
data class FinishInfo(val status: TaskStatus, val title: String, val message: String, val taskId: Long, val durationMs: Long)

/** What the confirmation sheet says. */
data class ConfirmInfo(
    val app: String,
    val title: String,
    val previewLabel: String?,
    val preview: String?,
    val reason: String,
    val allowLabel: String,
)

/**
 * Glider's on-screen controls, drawn as accessibility overlays (no "draw over other apps"
 * permission needed): the bubble, the working pill with Stop, the confirmation sheet, the
 * finish message and a ring where Glider touches. A 1-pixel watcher notices when the user
 * touches the screen during a task.
 */
class Overlay(private val service: GliderAccessibilityService) {
    private object K {
        const val CREAM = 0xFFFAF6F1.toInt()
        const val INK = 0xFF2A2420.toInt()
        const val BODY = 0xFF4E463F.toInt()
        const val MUTED = 0xFF6E645B.toInt()
        const val PILL = 0xFF2A2420.toInt()
        const val PILL_SUB = 0xFFD9CFC4.toInt()
        const val GLOW = 0xFFF2A27C.toInt()
        const val ACCENT = 0xFFC4501F.toInt()
        const val BORDER = 0xFFEADFD3.toInt()
        const val FILL = 0xFFF3ECE4.toInt()
        const val SAGE_TINT = 0xFFEAF4EE.toInt()
        const val DANGER_TINT = 0xFFFCE9DF.toInt()
        const val HANDLE = 0xFFE2D8CD.toInt()
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val dp = service.resources.displayMetrics.density

    private var bubble: View? = null
    private var pill: View? = null
    private var pillParams: LP? = null
    private var pillTitle: TextView? = null
    private var pillSub: TextView? = null
    private var pillSpinner: View? = null
    private var pillPause: View? = null
    private var dim: View? = null
    private var sheet: View? = null
    private var toast: View? = null
    private var watcher: View? = null
    private var taskName = ""

    /** The screen height the bubble's position was set for. */
    private var bubbleScreenH = 0
    private var appOpen = false
    private var stepSub = ""
    private val restoreSub = Runnable { pillSub?.apply { text = stepSub; maxLines = 1 } }
    private val hideToast = Runnable { removeToast() }

    /** Uptime of the last touch anywhere outside Glider's watcher window. */
    @Volatile var lastOutsideTouch = 0L
        private set
    @Volatile private var ownTouchAt = 0L
    @Volatile private var confirming = false
    @Volatile private var confirmEndedAt = 0L

    /** Glider's question screen is up: touches there are the user answering Glider, not taking over. */
    @Volatile private var asking = false
    @Volatile private var askStartedAt = 0L
    @Volatile private var askEndedAt = 0L
    @Volatile private var regions: List<Rect> = emptyList()

    /** True when a touch at [t] was the user using Glider's own controls. */
    fun isOwnInteraction(t: Long): Boolean =
        confirming || asking ||
            abs(t - ownTouchAt) < 800 ||
            (t >= confirmEndedAt - 100 && t - confirmEndedAt < 800) ||
            (askStartedAt > 0 && t >= askStartedAt - 100 && (asking || t <= askEndedAt + 800))

    /** Screen rectangles of Glider's own controls; the gate refuses taps inside them. */
    fun ownRegions(): List<Rect> = regions

    // --- Helpers ---------------------------------------------------------------------------

    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun px(v: Int) = (v * dp).roundToInt()

    /** The screen's current size in pixels; it changes with rotation, folding and split screen. */
    private fun screen(): Pair<Int, Int> = runCatching {
        val b = wm.currentWindowMetrics.bounds
        b.width() to b.height()
    }.getOrDefault(service.resources.displayMetrics.widthPixels to service.resources.displayMetrics.heightPixels)

    /** The pill and the finish message: the screen's width less a margin, never wider than a phone. */
    private fun barWidth(): Int = minOf(px(560), screen().first - px(32))

    /** The confirmation sheet: full width on phones, a centred sheet on tablets and in landscape. */
    private fun sheetWidth(): Int = minOf(px(640), screen().first)

    /** Keeps Glider's controls the right size and on screen after a rotation or a size change. */
    fun onScreenChanged() = ui {
        listOf(pill, toast).forEach { v ->
            val p = v?.layoutParams as? LP ?: return@forEach
            p.width = barWidth()
            runCatching { wm.updateViewLayout(v, p) }
        }
        (sheet?.layoutParams as? LP)?.let { p ->
            p.width = sheetWidth()
            runCatching { wm.updateViewLayout(sheet, p) }
        }
        (bubble?.layoutParams as? LP)?.let { p ->
            // Same place relative to the screen's height, so it stays where the thumb expects it.
            val (_, h) = screen()
            val fraction = if (bubbleScreenH > 0) p.y.toFloat() / bubbleScreenH else 0.5f
            p.y = (fraction * h).roundToInt().coerceIn(0, (h - px(60)).coerceAtLeast(0))
            bubbleScreenH = h
            runCatching { wm.updateViewLayout(bubble, p) }
        }
        refreshRegions()
    }

    private fun params(w: Int, h: Int, flags: Int, gravity: Int) =
        LP(w, h, LP.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).also { it.gravity = gravity }

    private fun shape(color: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * dp
        if (stroke != null) setStroke(px(1), stroke)
    }

    private fun text(s: String, sizeSp: Float, weight: Int, color: Int, lines: Int = 1) = TextView(service).apply {
        text = s
        textSize = sizeSp
        typeface = Fonts.get(service, weight)
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setLineSpacing(0f, 1.15f)
    }

    private fun icon(res: Int, sizeDp: Int) = ImageView(service).apply {
        setImageResource(res)
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
    }

    private fun circle(color: Int, sizeDp: Int, child: View) = FrameLayout(service).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        addView(child, FrameLayout.LayoutParams(px(sizeDp / 2), px(sizeDp / 2), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun View.markOwnTouches(): View = apply {
        setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) ownTouchAt = SystemClock.uptimeMillis()
            false
        }
    }

    private fun refreshRegions() {
        regions = listOfNotNull(bubble, pill, sheet, toast).filter { it.isAttachedToWindow && it.visibility == View.VISIBLE }.map { v ->
            val loc = IntArray(2).also { v.getLocationOnScreen(it) }
            Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
        }
    }

    private fun addView(v: View, p: LP) {
        runCatching { wm.addView(v, p) }
        v.viewTreeObserver.addOnGlobalLayoutListener { refreshRegions() }
    }

    /** Draws under the status and navigation bars, so the sheet reaches the bottom edge. */
    private fun LP.edgeToEdge(): LP = apply { setFitInsetsTypes(0) }

    private fun navBarHeight(): Int = runCatching {
        wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
    }.getOrDefault(0)

    private fun remove(v: View?) {
        if (v != null && v.isAttachedToWindow) runCatching { wm.removeView(v) }
    }

    private fun button(label: String, filled: Boolean, onClick: () -> Unit) = TextView(service).apply {
        text = label
        textSize = 16f
        typeface = Fonts.get(service, 700)
        gravity = Gravity.CENTER
        setTextColor(if (filled) Color.WHITE else K.INK)
        background = if (filled) shape(K.ACCENT, 27f) else shape(Color.WHITE, 27f, K.BORDER)
        isClickable = true
        defaultFocusHighlightEnabled = false
        contentDescription = label
        setOnClickListener { onClick() }
        markOwnTouches()
    }

    // --- Bubble ----------------------------------------------------------------------------

    /** The user's "Show on screen" choice for the bubble. */
    private var bubbleOn = true

    /** Shows or removes the bubble for good (until turned back on in Settings). */
    fun bubbleEnabled(on: Boolean) = ui {
        bubbleOn = on
        if (on) {
            showBubble()
        } else {
            remove(bubble)
            bubble = null
            refreshRegions()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showBubble() = ui {
        if (!bubbleOn) return@ui
        if (bubble != null) {
            bubble?.visibility = if (appOpen) View.GONE else View.VISIBLE
            return@ui
        }
        val size = px(60)
        val v = FrameLayout(service).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            elevation = 8 * dp
            contentDescription = "Glider: give a task. Hold to talk."
            addView(ImageView(service).apply { setImageResource(R.drawable.ic_glider_plane) }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = px(14) })
        }
        val p = params(size, size, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_LAYOUT_NO_LIMITS, Gravity.TOP or Gravity.END).apply {
            x = -px(12) // tucked against the edge
            y = screen().second / 2
            bubbleScreenH = screen().second
        }
        var downY = 0f
        var startY = 0
        var moved = false
        var downAt = 0L
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    ownTouchAt = SystemClock.uptimeMillis()
                    downY = e.rawY
                    startY = p.y
                    moved = false
                    downAt = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (e.rawY - downY).roundToInt()
                    if (abs(dy) > px(8)) moved = true
                    if (moved) {
                        val h = screen().second
                        p.y = (startY + dy).coerceIn(0, (h - px(60)).coerceAtLeast(0))
                        bubbleScreenH = h
                        runCatching { wm.updateViewLayout(v, p) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) openPrompt(voice = SystemClock.uptimeMillis() - downAt > 500)
            }
            true
        }
        bubble = v
        if (appOpen) v.visibility = View.GONE
        addView(v, p)
    }

    /** Hides the working pill while Glider's question screen is up; the question takes the whole screen. */
    fun questionOpen(open: Boolean) {
        if (open) {
            if (!asking) askStartedAt = SystemClock.uptimeMillis()
            asking = true
        } else if (asking) {
            asking = false
            askEndedAt = SystemClock.uptimeMillis()
        }
        ui { showPillAgain(open) }
    }

    private fun showPillAgain(open: Boolean) {
        pill?.visibility = if (open) View.GONE else View.VISIBLE
        refreshRegions()
    }

    /** Hides the bubble while Glider's own screens are open; it would only cover them. */
    fun appOpen(open: Boolean) = ui {
        appOpen = open
        if (pill == null) bubble?.visibility = if (open) View.GONE else View.VISIBLE
    }

    private fun openPrompt(voice: Boolean) {
        if (voice) return service.startListening("bubble")
        val i = Intent(service, CommandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching { service.startActivity(i) }
    }

    // --- Working pill -----------------------------------------------------------------------

    fun showRun(task: String) = ui {
        removeToast()
        taskName = task
        stepSub = task
        if (pill == null) {
            val spinner = ProgressBar(service).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(K.GLOW)
                layoutParams = LinearLayout.LayoutParams(px(24), px(24))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val pause = icon(R.drawable.ic_pause, 24).apply { visibility = View.GONE }
            val title = text("Starting", 15f, 700, K.CREAM)
            val sub = text(task, 12f, 500, K.PILL_SUB)
            val texts = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(3) })
            }
            val stop = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = shape(0x24FAF6F1, 20f)
                setPadding(px(12), 0, px(14), 0)
                addView(icon(R.drawable.ic_stop_square, 16))
                addView(text("Stop", 14f, 700, K.CREAM), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(6) })
                isClickable = true
                contentDescription = "Stop Glider"
                setOnClickListener { AgentController.stop("You tapped Stop.") }
                markOwnTouches()
            }
            val row = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = shape(K.PILL, 26f)
                elevation = 10 * dp
                setPadding(px(14), px(10), px(10), px(10))
                addView(spinner)
                addView(pause)
                addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(12); rightMargin = px(10) })
                addView(stop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                markOwnTouches()
            }
            pill = row
            pillTitle = title
            pillSub = sub
            pillSpinner = spinner
            pillPause = pause
            val p = params(
                barWidth(), LP.WRAP_CONTENT,
                LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply { y = px(16) }
            pillParams = p
            addView(row, p)
        }
        pillTitle?.text = "Starting"
        pillSub?.text = task
        if (watcher == null) {
            val w = View(service)
            w.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) lastOutsideTouch = SystemClock.uptimeMillis()
                false
            }
            watcher = w
            addView(w, params(1, 1, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_WATCH_OUTSIDE_TOUCH, Gravity.TOP or Gravity.START))
        }
        bubble?.visibility = View.GONE
    }

    /** The pill's main line and step counter. */
    fun status(text: String, step: Int) = ui {
        if (confirming) return@ui
        pillTitle?.text = text
        stepSub = if (step > 1) "Step $step · $taskName" else taskName
        if (pillSub?.maxLines == 1) pillSub?.text = stepSub
    }

    /** Something the model says to the user, shown under the status for a few seconds. */
    fun say(text: String) = ui {
        val s = pillSub ?: return@ui
        s.maxLines = 3
        s.text = text
        main.removeCallbacks(restoreSub)
        main.postDelayed(restoreSub, 8_000)
    }

    private fun waiting(on: Boolean) = ui {
        pillSpinner?.visibility = if (on) View.GONE else View.VISIBLE
        pillPause?.visibility = if (on) View.VISIBLE else View.GONE
        if (on) pillTitle?.text = "Waiting for your OK"
    }

    // --- Confirmation sheet -----------------------------------------------------------------

    /** Asks the user; false on "Stop task", timeout or Stop. */
    suspend fun confirm(info: ConfirmInfo, timeoutMs: Long = 30_000): Boolean {
        confirming = true
        waiting(true)
        val answer = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                ui { showSheet(info) { value -> if (cont.isActive) cont.resume(value) } }
                cont.invokeOnCancellation { ui { removeSheet() } }
            }
        } ?: false
        ui { removeSheet() }
        confirmEndedAt = SystemClock.uptimeMillis()
        confirming = false
        waiting(false)
        return answer
    }

    private fun showSheet(info: ConfirmInfo, answer: (Boolean) -> Unit) {
        removeSheet()
        val shade = View(service).apply { setBackgroundColor(0x6B2A2420) }
        dim = shade
        addView(shade, params(LP.MATCH_PARENT, LP.MATCH_PARENT, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCHABLE or LP.FLAG_LAYOUT_NO_LIMITS, Gravity.TOP or Gravity.START).edgeToEdge())

        val col = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadii = floatArrayOf(30 * dp, 30 * dp, 30 * dp, 30 * dp, 0f, 0f, 0f, 0f)
            }
            elevation = 16 * dp
            setPadding(px(20), px(12), px(20), px(28) + navBarHeight())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            markOwnTouches()
        }
        fun gap(h: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(h) }
        col.addView(View(service).apply { background = shape(K.HANDLE, 3f) }, LinearLayout.LayoutParams(px(40), px(5)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        val chip = text("In ${info.app}", 13f, 700, K.BODY).apply {
            background = shape(K.FILL, 999f)
            setPadding(px(12), px(6), px(12), px(6))
        }
        col.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(16) })
        col.addView(text(info.title, 24f, 800, K.INK, 3).apply { letterSpacing = -0.02f; isAccessibilityHeading = true }, gap(14))

        if (!info.preview.isNullOrBlank()) {
            val box = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                background = shape(K.CREAM, 20f)
                setPadding(px(16), px(14), px(16), px(14))
                if (!info.previewLabel.isNullOrBlank()) addView(text(info.previewLabel, 13f, 600, K.MUTED))
                addView(text(info.preview, 17f, 700, K.INK, 4), gap(if (info.previewLabel.isNullOrBlank()) 0 else 6))
            }
            col.addView(box, gap(14))
        }

        val reason = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(icon(R.drawable.ic_shield, 18))
            addView(text(info.reason, 14f, 500, K.BODY, 3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(10) })
        }
        col.addView(reason, gap(14))

        val buttons = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("Stop task", false) { answer(false) }, LinearLayout.LayoutParams(0, px(54), 1f))
            addView(button(info.allowLabel, true) { answer(true) }, LinearLayout.LayoutParams(0, px(54), 1f).apply { leftMargin = px(10) })
        }
        col.addView(buttons, gap(18))
        col.addView(text("No answer in 30 seconds stops the task.", 12f, 500, K.MUTED).apply { gravity = Gravity.CENTER }, gap(10))

        // Screen readers announce a pane's title when it appears.
        col.accessibilityPaneTitle = info.title
        // Scrolls when the screen is short (landscape, split screen, large text).
        val holder = ScrollView(service).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col)
        }
        sheet = holder
        addView(holder, params(sheetWidth(), LP.WRAP_CONTENT, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_LAYOUT_NO_LIMITS, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).edgeToEdge())
        raisePill()
    }

    /** Puts the working pill back on top of the dim layer, so Stop stays bright and reachable. */
    private fun raisePill() {
        val v = pill ?: return
        val p = pillParams ?: return
        if (!v.isAttachedToWindow) return
        runCatching {
            wm.removeViewImmediate(v)
            addView(v, p)
        }
    }

    private fun removeSheet() {
        remove(sheet)
        sheet = null
        remove(dim)
        dim = null
        refreshRegions()
    }

    // --- Finish message ---------------------------------------------------------------------

    /** Shows how the task ended for a few seconds, then puts the bubble back. */
    fun finish(info: FinishInfo) = ui {
        remove(watcher)
        watcher = null
        removeSheet()
        confirming = false
        remove(pill)
        pill = null
        pillTitle = null
        pillSub = null
        main.removeCallbacks(restoreSub)
        showToast(info)
        showBubble()
    }

    private fun showToast(info: FinishInfo) {
        removeToast()
        val (tint, res) = when (info.status) {
            TaskStatus.DONE -> K.SAGE_TINT to R.drawable.ic_check
            TaskStatus.STOPPED -> K.FILL to R.drawable.ic_stop_muted
            else -> K.DANGER_TINT to R.drawable.ic_alert
        }
        val secs = if (info.durationMs >= 1000 && info.status == TaskStatus.DONE) " in ${(info.durationMs + 500) / 1000} s" else ""
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(Color.WHITE, 24f)
            elevation = 12 * dp
            setPadding(px(12), px(12), px(8), px(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(circle(tint, 40, ImageView(service).apply { setImageResource(res) }))
            val texts = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(info.title + secs, 15f, 800, K.INK))
                addView(text(info.message, 13f, 500, K.BODY, 2), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(2) })
            }
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(12); rightMargin = px(6) })
            val view = text("View steps", 14f, 700, 0xFFA63F14.toInt()).apply {
                setPadding(px(10), px(12), px(10), px(12))
                isClickable = true
                defaultFocusHighlightEnabled = false
                setOnClickListener {
                    removeToast()
                    val i = Intent(service, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(MainActivity.EXTRA_TASK_ID, info.taskId)
                    runCatching { service.startActivity(i) }
                }
                markOwnTouches()
            }
            addView(view)
            markOwnTouches()
        }
        toast = row
        addView(row, params(barWidth(), LP.WRAP_CONTENT, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { y = px(16) })
        main.removeCallbacks(hideToast)
        main.postDelayed(hideToast, 8_000)
    }

    private fun removeToast() {
        main.removeCallbacks(hideToast)
        remove(toast)
        toast = null
        refreshRegions()
    }

    // --- Touch ring --------------------------------------------------------------------------

    fun showTouch(x: Float, y: Float) = ui {
        val size = px(48)
        val ring = View(service).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x24C4501F)
                setStroke(px(3), K.ACCENT)
            }
        }
        val p = params(size, size, LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCHABLE or LP.FLAG_LAYOUT_NO_LIMITS, Gravity.TOP or Gravity.START).apply {
            this.x = (x - size / 2).roundToInt()
            this.y = (y - size / 2).roundToInt()
        }
        runCatching { wm.addView(ring, p) }
        ring.animate().alpha(0f).setStartDelay(250).setDuration(300).withEndAction { remove(ring) }.start()
    }

    fun removeAll() = ui {
        listOf(bubble, pill, sheet, dim, toast, watcher).forEach { remove(it) }
        bubble = null
        pill = null
        sheet = null
        dim = null
        toast = null
        watcher = null
    }
}
