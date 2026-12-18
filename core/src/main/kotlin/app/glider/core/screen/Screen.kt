package app.glider.core.screen

/** A rectangle in screenshot pixels. */
data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val area: Long get() = width.toLong() * height.toLong()
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

/**
 * One on-screen control from the accessibility tree, numbered for this turn
 * only. [label] never holds a password field's value.
 */
data class Element(
    val id: Int,
    val role: String,
    val label: String,
    val bounds: Rect,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val selected: Boolean = false,
    val password: Boolean = false,
    val hint: String = "",
    val viewId: String = "",
    val packageName: String = "",
    val inDialog: Boolean = false,
) {
    /** The words the safety gate reads: label, hint and the view id's last segment. */
    val gateText: String
        get() = listOf(label, hint, viewId.substringAfterLast('/').replace('_', ' '))
            .filter { it.isNotBlank() }
            .joinToString(" ")

    /** One line of the per-turn element table. */
    fun describe(): String {
        val flags = buildList {
            if (inDialog) add("dialog")
            if (focused) add("focused")
            if (password) add("password")
            if (editable && !password) add("field")
            if (checkable) add(if (checked) "on" else "off")
            if (selected) add("selected")
            if (scrollable) add("scrollable")
            if (!enabled) add("disabled")
        }
        val name = label.ifBlank { hint }.replace('\n', ' ').replace('"', '\'').take(80)
        val hintPart = if (hint.isNotBlank() && label.isNotBlank() && hint != label) " hint \"${hint.take(40)}\"" else ""
        val flagPart = if (flags.isEmpty()) "" else " (" + flags.joinToString(", ") + ")"
        return "#$id $role \"$name\"$hintPart @ ${bounds.centerX},${bounds.centerY} ${bounds.width}x${bounds.height}$flagPart"
    }
}

/** What the planner sees at the start of a turn. */
class Observation(
    /** JPEG of the screen, scaled to [width] x [height]; null if the screen could not be captured. */
    val jpeg: ByteArray?,
    val width: Int,
    val height: Int,
    val elements: List<Element>,
    val packageName: String,
    val appLabel: String,
    val keyboardVisible: Boolean = false,
    /** The foreground app blocks screenshots (FLAG_SECURE): the image is black or missing. */
    val secureScreen: Boolean = false,
    /** Glider's own overlay (bubble, pill, Stop button), never a target. */
    val ownRegions: List<Rect> = emptyList(),
    val elementsTruncated: Boolean = false,
) {
    fun element(id: Int): Element? = elements.firstOrNull { it.id == id }

    val focused: Element? get() = elements.firstOrNull { it.focused && it.editable } ?: elements.firstOrNull { it.focused }

    /** The most specific element under a point, preferring ones that can be acted on. */
    fun hitTest(x: Int, y: Int): Element? {
        val under = elements.filter { it.bounds.contains(x, y) }
        if (under.isEmpty()) return null
        val actionable = under.filter { it.clickable || it.editable || it.checkable }
        return (actionable.ifEmpty { under }).minByOrNull { it.bounds.area }
    }

    fun inOwnRegion(x: Int, y: Int): Boolean = ownRegions.any { it.contains(x, y) }

    fun inBounds(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height
}
