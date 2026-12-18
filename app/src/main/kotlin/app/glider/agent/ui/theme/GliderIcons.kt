package app.glider.agent.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Glider's line icons (24 × 24, round strokes), drawn from the same paths as the design mockup. */
object GliderIcons {
    private fun line(name: String, d: String, width: Float = 1.9f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    private fun solid(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black)).build()

    val Plane = line("plane", "M3 11.5L21 3l-6.5 18-3.2-7.3z M11.3 13.7L21 3", 2f)
    val Sliders = line("sliders", "M4 7h10M18 7h2M4 17h4M12 17h8 M18 7a2 2 0 1 1-4 0 2 2 0 0 1 4 0z M12 17a2 2 0 1 1-4 0 2 2 0 0 1 4 0z")
    val Mic = line("mic", "M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z M5 11a7 7 0 0 0 14 0 M12 18v3", 2f)
    val ArrowRight = line("arrowRight", "M5 12h14M13 6l6 6-6 6", 2.2f)
    val ArrowUp = line("arrowUp", "M12 19V5M6 11l6-6 6 6", 2.4f)
    val Check = line("check", "M5 12.5l4.5 4.5L19 7.5", 2.5f)
    val ChevronRight = line("chevronRight", "M9 6l6 6-6 6", 2f)
    val ChevronLeft = line("chevronLeft", "M15 6l-6 6 6 6", 2f)
    val ChevronDown = line("chevronDown", "M6 9l6 6 6-6", 2f)
    val Eye = line("eye", "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z")
    val App = line("app", "M4 8a4 4 0 0 1 4-4h8a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4z M9 15l6-6 M10 9h5v5")
    val Tap = line("tap", "M9 11V5.5a1.5 1.5 0 0 1 3 0V11 M12 10V9a1.5 1.5 0 0 1 3 0v2 M15 11a1.5 1.5 0 0 1 3 0v4a6 6 0 0 1-6 6h-1a6 6 0 0 1-4.9-2.6L3.6 15a1.5 1.5 0 0 1 2.4-1.8L9 16")
    val Keyboard = line("keyboard", "M5 6h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z M7 10h.01 M11 10h.01 M15 10h.01 M7 14h10")
    val Scroll = line("scroll", "M12 4v16 M8 8l4-4 4 4 M8 16l4 4 4-4")
    val Back = line("back", "M19 12H5M11 6l-6 6 6 6")
    val Shield = line("shield", "M12 3l7 3v6c0 4.5-3 7.5-7 9-4-1.5-7-4.5-7-9V6z")
    val Lock = line("lock", "M5 12a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2z M8 10V8a4 4 0 0 1 8 0v2")
    val Globe = line("globe", "M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z M3 12h18 M12 3a14 14 0 0 1 0 18 M12 3a14 14 0 0 0 0 18")
    val Person = line("person", "M12 6a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3z M5 8l7 1.5L19 8 M12 9.5V14l-3 6 M12 14l3 6")
    val Info = line("info", "M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z M12 11v5 M12 8h.01")
    val Bolt = line("bolt", "M13 2L4 14h7l-1 8 9-12h-7z")
    val Chip = line("chip", "M6 8a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2z M9 2v4 M15 2v4 M9 18v4 M15 18v4 M2 9h4 M2 15h4 M18 9h4 M18 15h4")
    val Key = line("key", "M12 15a4 4 0 1 1-4-4 M11 12l9-9 M17 6l3 3")
    val Camera = line("camera", "M4 7a2 2 0 0 1 2-2h2l1.5-2h5L16 5h2a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z")
    val Lines = line("lines", "M4 6h16 M4 12h10 M4 18h13")
    val Message = line("message", "M4 5h16v11H9l-5 4z")
    val Phone = line("phone", "M6.6 3.5h3l1.5 4.3-2 1.4a11 11 0 0 0 5.7 5.7l1.4-2 4.3 1.5v3a2 2 0 0 1-2.2 2A16.5 16.5 0 0 1 4.6 5.7a2 2 0 0 1 2-2.2z")
    val Speaker = line("speaker", "M4 9.5h3.5L12 5.5v13l-4.5-4H4z M16 9a4 4 0 0 1 0 6 M18.5 6.5a7.5 7.5 0 0 1 0 11")
    val Pause = line("pause", "M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z M9 9v6 M15 9v6")
    val Code = line("code", "M8 9l-4 3 4 3M16 9l4 3-4 3M14 5l-4 14")
    val Alert = line("alert", "M12 8v5M12 16.5h.01M10.3 3.9L2.6 17.3a2 2 0 0 0 1.7 3h15.4a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z")
    val Share = line("share", "M12 3v12 M7 8l5-5 5 5 M5 14v5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-5")
    val Again = line("again", "M20 11a8 8 0 1 0-2.3 5.7 M20 5v6h-6")
    val Trash = line("trash", "M4 7h16 M10 11v6 M14 11v6 M6 7l1 13h10l1-13 M9 7V4h6v3")
    val StopSquare = solid("stop", "M7 5h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z")
}
