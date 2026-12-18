package app.glider.agent.access

import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import app.glider.agent.GliderApp
import app.glider.agent.overlay.Overlay
import app.glider.agent.run.AgentController
import app.glider.agent.ui.CommandActivity
import app.glider.agent.ui.ListenActivity
import app.glider.agent.ui.MainActivity
import app.glider.core.input.KeyDecision
import app.glider.core.input.ShortcutEffect
import app.glider.core.input.VolumeShortcut
import app.glider.core.input.VolumeUpShortcut
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Glider's hands and eyes: screenshots, the accessibility tree, gestures and
 * global actions. It also hosts the overlay (bubble, status pill, Stop,
 * confirmations), the kill switch (Volume Down twice stops a task) and the
 * shortcuts that start listening: Volume Up (held or pressed twice, see
 * [VolumeUpShortcut]) and Android's accessibility button and shortcut.
 */
class GliderAccessibilityService : AccessibilityService() {
    companion object {
        private val current = MutableStateFlow<GliderAccessibilityService?>(null)
        val instance: StateFlow<GliderAccessibilityService?> = current
    }

    lateinit var overlay: Overlay
        private set

    /** Last time another app's screen changed (uptime ms), for settling. */
    val lastEventAt = AtomicLong(0)

    /** Last time a window appeared or changed state (an app or page opened), uptime ms. */
    val lastWindowChangeAt = AtomicLong(0)

    /**
     * Until when (uptime ms) touches are Glider's own: its gestures, and the synthetic touch
     * events some apps and system transitions produce right after Glider acts.
     */
    @Volatile var ownGestureUntil = 0L
        private set

    fun markOwnAction(graceMs: Long = 800) {
        ownGestureUntil = maxOf(ownGestureUntil, SystemClock.uptimeMillis() + graceMs)
    }

    private var volumeDownAt = 0L
    private var volumeDownHeld = false
    private val main = Handler(Looper.getMainLooper())
    private var volumeUp = VolumeUpShortcut(VolumeShortcut.OFF)
    private var volumeUpMode = VolumeShortcut.OFF
    private val wakeVolumeUp = Runnable { apply(volumeUp.wake(SystemClock.uptimeMillis())) }

    /**
     * Android's accessibility button, and its accessibility shortcut (holding both volume keys)
     * when the user assigns it to Glider: both start listening. Declaring
     * `flagRequestAccessibilityButton` is what makes the shortcut call this instead of turning
     * Glider's service off.
     */
    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = startListening("accessibility button")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = Overlay(this)
        // Glider's own screen may already be open (the user just turned Glider on from it).
        overlay.appOpen(MainActivity.inFront || CommandActivity.inFront || ListenActivity.active)
        applyOnScreen()
        runCatching { accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback) }
        current.value = this
    }

    /**
     * The user's "Show on screen" choices: the bubble, and Android's accessibility button. Without
     * the button flag Android drops Glider from its accessibility button and shortcut.
     */
    fun applyOnScreen() {
        val s = GliderApp.settings
        overlay.bubbleEnabled(s.showBubble)
        runCatching {
            val info = serviceInfo
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
            val wanted = if (s.showAccessibilityButton) info.flags or flag else info.flags and flag.inv()
            if (wanted != info.flags) {
                info.flags = wanted
                serviceInfo = info
            }
        }
    }

    /**
     * Opens the listening screen: the user asked for Glider with a shortcut. While a task runs it
     * says how to stop instead, so a shortcut never starts a second task.
     */
    fun startListening(source: String) {
        if (AgentController.state.value.running) {
            overlay.say("Glider is already working. Tap Stop or press Volume Down twice to stop it.")
            return
        }
        val i = Intent(this, ListenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ListenActivity.EXTRA_SOURCE, source)
        runCatching { startActivity(i) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName == packageName) return
        val now = SystemClock.uptimeMillis()
        lastEventAt.set(now)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            lastWindowChangeAt.set(now)
        }
    }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> volumeDown(event)
        KeyEvent.KEYCODE_VOLUME_UP -> volumeUp(event)
        else -> false
    }

    /** Volume Down twice stops a running task; the volume still changes as usual. */
    private fun volumeDown(event: KeyEvent): Boolean {
        volumeDownHeld = event.action == KeyEvent.ACTION_DOWN
        if (volumeDownHeld) cancelVolumeUp() // both keys: Android's own accessibility shortcut
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return false
        if (!AgentController.state.value.running) return false
        val now = SystemClock.uptimeMillis()
        if (now - volumeDownAt < 900) {
            volumeDownAt = 0
            AgentController.stop("You pressed Volume Down twice.")
            return true
        }
        volumeDownAt = now
        return false
    }

    /** Volume Up held (or pressed twice) starts listening; a normal press still raises the volume. */
    private fun volumeUp(event: KeyEvent): Boolean {
        val mode = GliderApp.settings.volumeShortcut
        if (mode != volumeUpMode) {
            cancelVolumeUp()
            volumeUpMode = mode
            volumeUp = VolumeUpShortcut(mode)
        }
        if (!volumeShortcutApplies()) {
            cancelVolumeUp()
            return false
        }
        val now = SystemClock.uptimeMillis()
        val decision = when (event.action) {
            KeyEvent.ACTION_DOWN -> volumeUp.down(now, event.repeatCount)
            KeyEvent.ACTION_UP -> volumeUp.up(now)
            else -> return false
        }
        apply(decision)
        return decision.consume
    }

    /**
     * Only when the user can see and use the phone, nothing else needs the button (a call, a
     * ringing phone, Android's both-keys shortcut) and Glider is idle.
     */
    private fun volumeShortcutApplies(): Boolean {
        if (volumeUpMode == VolumeShortcut.OFF || volumeDownHeld) return false
        if (AgentController.state.value.running || ListenActivity.active) return false
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        return power.isInteractive && !keyguard.isKeyguardLocked && audio.mode == AudioManager.MODE_NORMAL
    }

    private fun apply(decision: KeyDecision) {
        decision.effects.forEach { effect ->
            when (effect) {
                ShortcutEffect.LISTEN -> startListening("volume up")
                ShortcutEffect.VOLUME_UP -> runCatching {
                    getSystemService(AudioManager::class.java).adjustSuggestedStreamVolume(
                        AudioManager.ADJUST_RAISE,
                        AudioManager.USE_DEFAULT_STREAM_TYPE,
                        AudioManager.FLAG_SHOW_UI,
                    )
                }
            }
        }
        decision.wakeAt?.let {
            main.removeCallbacks(wakeVolumeUp)
            main.postAtTime(wakeVolumeUp, it)
        }
    }

    private fun cancelVolumeUp() {
        main.removeCallbacks(wakeVolumeUp)
        volumeUp.reset()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (this::overlay.isInitialized) overlay.onScreenChanged()
    }

    override fun onDestroy() {
        current.value = null
        cancelVolumeUp()
        runCatching { accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback) }
        AgentController.stop("Glider's accessibility service was turned off.")
        if (this::overlay.isInitialized) overlay.removeAll()
        super.onDestroy()
    }

    /**
     * Waits until Glider's own screens (the prompt, the main screen) have left, so the first
     * screenshot shows the app the user wants to act on. At most [maxMs].
     */
    suspend fun awaitOwnWindowsGone(maxMs: Long = 1_200) {
        val deadline = SystemClock.uptimeMillis() + maxMs
        while (SystemClock.uptimeMillis() < deadline) {
            val mine = runCatching {
                windows.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName == packageName }
            }.getOrDefault(false)
            if (!mine) return
            delay(30)
        }
    }

    /** A software copy of the whole screen, or null when Android refuses. */
    suspend fun screenshot(): Bitmap? {
        repeat(3) { attempt ->
            val result = CompletableDeferred<Pair<Bitmap?, Int>>()
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(shot: ScreenshotResult) {
                        val hw = shot.hardwareBuffer
                        val bmp = runCatching {
                            Bitmap.wrapHardwareBuffer(hw, shot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        }.getOrNull()
                        hw.close()
                        result.complete(bmp to 0)
                    }

                    override fun onFailure(errorCode: Int) {
                        result.complete(null to errorCode)
                    }
                },
            )
            val (bmp, code) = withTimeoutOrNull(3_000) { result.await() } ?: (null to -1)
            if (bmp != null) return bmp
            // Android allows about three screenshots a second.
            if (code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || attempt == 2) return null
            delay(350)
        }
        return null
    }

    /** Runs one gesture; true when Android completed it. */
    suspend fun gesture(vararg strokes: GestureDescription.StrokeDescription): Boolean {
        val g = GestureDescription.Builder().apply { strokes.forEach { addStroke(it) } }.build()
        val total = strokes.maxOf { it.startTime + it.duration }
        ownGestureUntil = SystemClock.uptimeMillis() + total + 400
        val done = CompletableDeferred<Boolean>()
        val sent = dispatchGesture(
            g,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    done.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    done.complete(false)
                }
            },
            null,
        )
        if (!sent) return false
        val ok = withTimeoutOrNull(total + 3_000) { done.await() } ?: false
        ownGestureUntil = SystemClock.uptimeMillis() + 400
        return ok
    }

    fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, start: Long, duration: Long): GestureDescription.StrokeDescription {
        val p = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return GestureDescription.StrokeDescription(p, start, duration.coerceAtLeast(1))
    }
}
