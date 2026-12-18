package app.glider.agent.access

import android.graphics.Bitmap
import android.graphics.Rect as ARect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.glider.core.screen.Element
import app.glider.core.screen.Observation
import app.glider.core.screen.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** An observation plus what the executor needs to act on it. */
class Snapshot(
    val obs: Observation,
    val nodes: Map<Int, AccessibilityNodeInfo>,
    /** Recorded screen bounds per element, for the stale-target check. */
    val screenBounds: Map<Int, ARect>,
    /** Screenshot pixels per screen pixel. */
    val scale: Float,
    val screenWidth: Int,
    val screenHeight: Int,
)

/**
 * Builds the planner's view of the screen: a scaled JPEG and a numbered table
 * of the controls Android exposes. Glider's own overlay and the keyboard are
 * left out; password fields are listed without their value.
 */
class ScreenReader(private val service: GliderAccessibilityService) {
    companion object {
        const val MAX_LONG_SIDE = 1280
        const val MAX_ELEMENTS = 120
        const val JPEG_QUALITY = 70
    }

    @Volatile private var captureMs = 0L
    @Volatile private var treeMs = 0L

    /** Takes the screenshot and walks the accessibility tree at the same time. */
    suspend fun read(): Snapshot = coroutineScope {
        val screen = screenSize()
        val scale = MAX_LONG_SIDE.toFloat() / max(screen.first, screen.second).coerceAtLeast(MAX_LONG_SIDE)
        val shotW = (screen.first * scale).roundToInt()
        val shotH = (screen.second * scale).roundToInt()

        val t0 = android.os.SystemClock.uptimeMillis()
        val shot = async(Dispatchers.Default) {
            capture(shotW, shotH).also { captureMs = android.os.SystemClock.uptimeMillis() - t0 }
        }
        val tree = withContext(Dispatchers.Default) { readTree(screen, scale) }
        treeMs = android.os.SystemClock.uptimeMillis() - t0
        val (jpeg, black) = shot.await()
        if (app.glider.agent.BuildConfig.DEBUG) {
            android.util.Log.d("GliderTiming", "read: screenshot $captureMs ms, tree $treeMs ms (${tree.elements.size} elements)")
        }

        val own = service.overlay.ownRegions().map { r ->
            Rect((r.left * scale).roundToInt(), (r.top * scale).roundToInt(), (r.right * scale).roundToInt(), (r.bottom * scale).roundToInt())
        }

        val obs = Observation(
            jpeg = jpeg,
            width = shotW,
            height = shotH,
            elements = tree.elements,
            packageName = tree.pkg,
            appLabel = tree.label,
            keyboardVisible = tree.keyboard,
            secureScreen = black,
            ownRegions = own,
            elementsTruncated = tree.truncated,
        )
        Snapshot(obs, tree.nodes, tree.screenBounds, scale, screen.first, screen.second)
    }

    /** A scaled JPEG of the screen, and whether it is all black (the app blocks screenshots). */
    private suspend fun capture(shotW: Int, shotH: Int): Pair<ByteArray?, Boolean> {
        val shot = service.screenshot()
        var jpeg: ByteArray? = null
        var black = false
        if (shot != null) {
            val scaled = if (shot.width == shotW && shot.height == shotH) shot else Bitmap.createScaledBitmap(shot, shotW, shotH, true)
            black = isBlack(scaled)
            jpeg = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
            if (scaled !== shot) scaled.recycle()
            shot.recycle()
        }

        return jpeg to black
    }

    private class Tree(
        val elements: List<Element>,
        val nodes: Map<Int, AccessibilityNodeInfo>,
        val screenBounds: Map<Int, ARect>,
        val truncated: Boolean,
        val keyboard: Boolean,
        val pkg: String,
        val label: String,
    )

    private fun readTree(screen: Pair<Int, Int>, scale: Float): Tree {
        val nodes = LinkedHashMap<Int, AccessibilityNodeInfo>()
        val screenBounds = HashMap<Int, ARect>()
        val elements = mutableListOf<Element>()
        var truncated = false
        var keyboard = false
        val screenArea = screen.first.toLong() * screen.second

        val windows = runCatching { service.windows }.getOrDefault(emptyList())
            .sortedByDescending { it.layer }
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val bottomApp = appWindows.lastOrNull()

        for (w in windows) {
            when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> { keyboard = true; continue }
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> continue
            }
            val wb = ARect().also { w.getBoundsInScreen(it) }
            val area = wb.width().toLong() * wb.height()
            // Status and navigation bars add noise; the notification shade and system dialogs are large.
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && area < screenArea * 0.3) continue
            val root = w.root ?: continue
            if (root.packageName == service.packageName) continue
            val dialog = w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w != bottomApp && area < screenArea * 0.9

            fun add(node: AccessibilityNodeInfo, label: String, role: String): Boolean {
                if (elements.size >= MAX_ELEMENTS) {
                    truncated = true
                    return false
                }
                val b = ARect().also { node.getBoundsInScreen(it) }
                if (!b.intersect(0, 0, screen.first, screen.second) || b.width() < 2 || b.height() < 2) return true
                val id = elements.size + 1
                val password = node.isPassword
                elements += Element(
                    id = id,
                    role = role,
                    label = if (password) "" else label.take(120),
                    bounds = Rect((b.left * scale).roundToInt(), (b.top * scale).roundToInt(), (b.right * scale).roundToInt(), (b.bottom * scale).roundToInt()),
                    clickable = node.isClickable || node.isLongClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checkable = node.isCheckable,
                    checked = isChecked(node),
                    enabled = node.isEnabled,
                    focused = node.isFocused,
                    selected = node.isSelected,
                    password = password,
                    hint = node.hintText?.toString().orEmpty().take(60),
                    viewId = node.viewIdResourceName.orEmpty(),
                    packageName = node.packageName?.toString().orEmpty(),
                    inDialog = dialog,
                )
                nodes[id] = node
                screenBounds[id] = b
                return true
            }

            fun visit(node: AccessibilityNodeInfo, insideActionable: Boolean, depth: Int): Boolean {
                if (depth > 40 || !node.isVisibleToUser) return true
                val actionable = node.isClickable || node.isLongClickable || node.isEditable || node.isCheckable || node.isScrollable
                val own = ownText(node)
                var childrenInside = insideActionable
                if (actionable) {
                    val label = own.ifBlank { if (node.isScrollable) "" else descendantText(node, 80) }
                    if (!add(node, label, roleOf(node))) return false
                    // Items of a list are targets of their own; a button's inner texts are not.
                    childrenInside = !node.isScrollable
                } else if (own.isNotBlank() && !insideActionable) {
                    if (!add(node, own, roleOf(node))) return false
                }
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    if (!visit(child, childrenInside, depth + 1)) return false
                }
                return true
            }
            if (!visit(root, insideActionable = false, depth = 0)) break
        }

        val active = runCatching { service.rootInActiveWindow }.getOrNull()
        val pkg = active?.packageName?.toString() ?: bottomApp?.root?.packageName?.toString().orEmpty()
        val label = runCatching {
            val pm = service.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault("")

        return Tree(elements, nodes, screenBounds, truncated, keyboard, pkg, label)
    }

    fun screenSize(): Pair<Int, Int> {
        val wm = service.getSystemService(android.view.WindowManager::class.java)
        val b = wm.currentWindowMetrics.bounds
        return b.width() to b.height()
    }

    @Suppress("DEPRECATION")
    private fun isChecked(node: AccessibilityNodeInfo): Boolean = node.isChecked

    private fun ownText(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return ""
        val text = node.text?.toString().orEmpty().trim()
        val desc = node.contentDescription?.toString().orEmpty().trim()
        return when {
            text.isNotEmpty() && desc.isNotEmpty() && desc != text -> "$text ($desc)"
            text.isNotEmpty() -> text
            else -> desc
        }.replace(Regex("\\s+"), " ")
    }

    private fun descendantText(node: AccessibilityNodeInfo, limit: Int): String {
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (sb.length >= limit || depth > 6) return
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                if (!c.isVisibleToUser) continue
                val t = ownText(c)
                if (t.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append(" · ")
                    sb.append(t)
                }
                walk(c, depth + 1)
                if (sb.length >= limit) return
            }
        }
        walk(node, 0)
        return sb.toString().take(limit)
    }

    private fun roleOf(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty().substringAfterLast('.')
        return when {
            node.isEditable -> "field"
            cls.contains("Switch") || cls == "ToggleButton" -> "switch"
            cls.contains("CheckBox") -> "checkbox"
            cls.contains("RadioButton") -> "radio"
            cls.contains("SeekBar") || cls.contains("Slider") -> "slider"
            cls.contains("Spinner") -> "dropdown"
            cls.contains("WebView") -> "web"
            node.isScrollable -> "list"
            cls.contains("Image") && !node.isClickable -> "image"
            node.isClickable || node.isLongClickable -> "button"
            else -> "text"
        }
    }

    /** True when nearly every sampled pixel is black: the app blocks screenshots. */
    private fun isBlack(bmp: Bitmap): Boolean {
        var dark = 0
        var total = 0
        val stepX = max(1, bmp.width / 12)
        val stepY = max(1, bmp.height / 20)
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                if ((c shr 16 and 0xff) < 10 && (c shr 8 and 0xff) < 10 && (c and 0xff) < 10) dark++
                total++
                x += stepX
            }
            y += stepY
        }
        return total > 0 && dark >= total * 0.97
    }
}
