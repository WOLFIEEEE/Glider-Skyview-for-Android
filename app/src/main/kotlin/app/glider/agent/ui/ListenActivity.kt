package app.glider.agent.ui

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.run.Conversation
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.ui.theme.GliderTheme
import app.glider.agent.voice.SpeechInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The listening screen. A shortcut (Volume Up, the accessibility button or shortcut, the assistant
 * gesture, holding the bubble) opens it to hear a task; during a task Glider's `ask` opens it in
 * question mode to say a question and hear the answer. The app behind is dimmed; a pulsing orb in
 * the middle follows the voice and the words appear as they are heard. Not exported.
 */
class ListenActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SOURCE = "source"

        /** True while the listening screen is in front; Volume Up is left alone then. */
        @Volatile var active = false
            private set
    }

    private enum class Phase { SPEAKING, LISTENING, TYPING, HEARD, PROBLEM }

    /** What a problem's main button does. */
    private enum class Fix { RETRY, APP_SETTINGS, ACCESSIBILITY, OPEN_GLIDER }

    private var phase by mutableStateOf(Phase.LISTENING)
    private var words by mutableStateOf("")
    private var typed by mutableStateOf("")
    private var level by mutableFloatStateOf(0f)
    private var problem by mutableStateOf("")
    private var fix by mutableStateOf(Fix.RETRY)

    /** The question Glider is asking, in question mode; null when hearing a new task. */
    private var question by mutableStateOf<Conversation.Question?>(null)
    private var answered = false
    private var started = false
    private var askedForMic = false
    private lateinit var speech: SpeechInput

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else fail("Glider needs the microphone to hear you.", Fix.APP_SETTINGS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 31) {
            // Blur the app behind, where the phone supports it.
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = (24 * resources.displayMetrics.density).toInt() }
        }
        question = if (intent.getStringExtra(EXTRA_SOURCE) == "question") Conversation.question.value else null
        if (question != null) GliderAccessibilityService.instance.value?.overlay?.questionOpen(true)
        GliderApp.voice.warm()
        speech = SpeechInput(
            this,
            onPartial = { words = it },
            onFinal = { heard(it) },
            onError = { if (phase == Phase.LISTENING) fail(it, Fix.RETRY) },
            onListening = {},
            onLevel = { level = it },
        )
        // A question that is withdrawn (the task stopped or timed out) closes this screen.
        if (question != null) {
            lifecycleScope.launch { Conversation.question.collect { if (it == null && !isFinishing) close() } }
        }
        setContent { GliderTheme { Screen() } }
    }

    override fun onStart() {
        super.onStart()
        GliderAccessibilityService.instance.value?.overlay?.let {
            it.appOpen(true)
            if (question != null) it.questionOpen(true)
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        if (!started) {
            started = true
            window.decorView.post { window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
            begin()
        }
    }

    override fun onPause() {
        super.onPause()
        active = false
    }

    override fun onStop() {
        super.onStop()
        GliderAccessibilityService.instance.value?.overlay?.let {
            it.appOpen(false)
            it.questionOpen(false)
        }
        // Left for another app (not a permission dialog, which only pauses): stop listening.
        if (!isChangingConfigurations && !isFinishing) close()
    }

    override fun onDestroy() {
        speech.destroy()
        if (question != null && !answered) Conversation.answer(null)
        super.onDestroy()
    }

    /** Checks what listening needs, says the question if there is one, then listens. */
    private fun begin() {
        val q = question
        when {
            GliderAccessibilityService.instance.value == null ->
                fail("Glider is off. Turn it on in Accessibility settings, then try again.", Fix.ACCESSIBILITY)
            q == null && !GliderApp.settings.onboarded -> fail("Finish setting up Glider first.", Fix.OPEN_GLIDER)
            !speech.available -> if (q != null) phase = Phase.TYPING else fail("This phone has no speech recognizer. Type your task instead.", Fix.OPEN_GLIDER)
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                if (askedForMic && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                    fail("Glider needs the microphone to hear you.", Fix.APP_SETTINGS)
                } else {
                    askedForMic = true
                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
            q != null && q.speak -> {
                phase = Phase.SPEAKING
                lifecycleScope.launch {
                    GliderApp.voice.speakAndWait(q.text)
                    if (phase == Phase.SPEAKING) listen() // the mic starts after Glider stops talking
                }
            }
            else -> listen()
        }
    }

    private fun listen() {
        GliderApp.voice.stop()
        phase = Phase.LISTENING
        words = ""
        level = 0f
        speech.start()
    }

    private fun heard(text: String) {
        words = text
        phase = Phase.HEARD
        lifecycleScope.launch {
            delay(450) // long enough to read what Glider heard
            if (question != null) {
                reply(text)
            } else {
                val error = AgentController.start(text, byVoice = true)
                if (error == null) close() else fail(error, Fix.OPEN_GLIDER)
            }
        }
    }

    /** Hands the user's answer to the waiting task. */
    private fun reply(text: String) {
        answered = true
        Conversation.answer(text)
        close()
    }

    private fun fail(message: String, then: Fix) {
        speech.cancel()
        problem = message
        fix = then
        phase = Phase.PROBLEM
    }

    private fun close() {
        speech.cancel()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun typeInstead() {
        if (question != null) {
            speech.cancel()
            GliderApp.voice.stop()
            phase = Phase.TYPING
            return
        }
        startActivity(Intent(this, CommandActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        close()
    }

    private fun stopTask() {
        AgentController.stop("You stopped the task while Glider was asking.")
        close()
    }

    private fun runFix() {
        when (fix) {
            Fix.RETRY -> begin()
            Fix.APP_SETTINGS -> {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                close()
            }
            Fix.ACCESSIBILITY -> {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                close()
            }
            Fix.OPEN_GLIDER -> {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                close()
            }
        }
    }

    /** Darker where Android cannot blur the app behind (before Android 12). */
    private val veil = if (Build.VERSION.SDK_INT >= 31) {
        listOf(Color(0xE01C1714), Color(0xE02A2420), Color(0xE01C1714))
    } else {
        listOf(Color(0xFA1C1714), Color(0xFA2A2420), Color(0xFA1C1714))
    }

    @Composable
    private fun Screen() {
        val asking = question != null
        BackHandler { if (phase == Phase.TYPING) fail("Answer by voice, or type it.", Fix.RETRY) else close() }
        val calm = remember { MutableInteractionSource() }
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(veil))
                .imePadding()
                // Tapping the dimmed area cancels a new task; a question needs an explicit answer or Stop.
                .clickable(interactionSource = calm, indication = null, enabled = !asking, onClickLabel = "Cancel") { close() }
                .semantics { paneTitle = if (asking) "Glider is asking you" else "Glider is listening" },
        ) {
            // Sized from the space there is: small phones, landscape and tablets all fit.
            val short = maxHeight < 560.dp
            val orb: Dp = minOf(maxWidth * 0.62f, maxHeight * if (short) 0.34f else 0.3f).coerceIn(120.dp, 300.dp)
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = if (short) 10.dp else 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = this@BoxWithConstraints.maxHeight - 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    StatusLine()
                    question?.let { q ->
                        Text(
                            q.text,
                            style = MaterialTheme.typography.headlineMedium.copy(fontSize = if (short) 22.sp else 26.sp, lineHeight = if (short) 28.sp else 32.sp),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = if (short) 10.dp else 22.dp).semantics { heading() },
                        )
                    }
                    Spacer(Modifier.weight(1f).heightIn(min = 12.dp))
                    if (phase == Phase.TYPING) {
                        AnswerField()
                    } else {
                        Orb(
                            orb,
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClickLabel = "Done talking",
                            ) { if (phase == Phase.LISTENING) speech.stop() },
                        )
                        Spacer(Modifier.height(if (short) 12.dp else 24.dp))
                        Words(short)
                    }
                    Spacer(Modifier.weight(1.2f).heightIn(min = 12.dp))
                    Actions()
                }
            }
        }
    }

    @Composable
    private fun StatusLine() {
        val (text, dot) = when (phase) {
            Phase.SPEAKING -> "Glider is asking" to C.Sage
            Phase.LISTENING -> (if (question != null) "Listening for your answer" else "Glider is listening") to C.Accent
            Phase.TYPING -> "Type your answer" to C.Accent
            Phase.HEARD -> "Got it" to C.Sage
            Phase.PROBLEM -> (if (fix == Fix.RETRY) "Nothing heard" else "Glider can’t listen yet") to Color(0xFFD9CFC4)
        }
        Row(
            Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Text(text, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
        }
    }

    @Composable
    private fun Orb(size: Dp, modifier: Modifier) {
        val loop = rememberInfiniteTransition(label = "listen")
        val wave by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "rings")
        val breathe by loop.animateFloat(0.97f, 1.04f, infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
        val talk by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "talk")
        val voice by animateFloatAsState(
            when (phase) {
                Phase.LISTENING -> level
                Phase.SPEAKING -> 0.25f + talk * 0.35f // Glider's own voice: a steady speaking pulse
                else -> 0f
            },
            spring(stiffness = Spring.StiffnessMediumLow),
            label = "voice",
        )
        val color by animateColorAsState(
            when (phase) {
                Phase.LISTENING, Phase.TYPING -> C.Accent
                Phase.SPEAKING, Phase.HEARD -> C.Sage
                Phase.PROBLEM -> Color(0xFF6E645B)
            },
            label = "color",
        )
        val icon: ImageVector = when (phase) {
            Phase.LISTENING, Phase.TYPING -> GliderIcons.Mic
            Phase.SPEAKING -> GliderIcons.Speaker
            Phase.HEARD -> GliderIcons.Check
            Phase.PROBLEM -> GliderIcons.Alert
        }
        val moving = phase == Phase.LISTENING || phase == Phase.SPEAKING
        Box(
            modifier.size(size).semantics { contentDescription = if (phase == Phase.LISTENING) "Listening. Tap when you are done talking." else "" },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val base = this.size.minDimension * 0.21f
                val outer = this.size.minDimension / 2f
                if (moving) {
                    // Three rings travel outward and fade, like sound leaving the phone.
                    val ring = if (phase == Phase.SPEAKING) Color(0xFF9FD3B8) else Color(0xFFF2A27C)
                    repeat(3) { i ->
                        val p = (wave + i / 3f) % 1f
                        val r = base + (outer - base) * p
                        drawCircle(ring.copy(alpha = 0.5f * (1f - p) * (1f - p)), radius = r, center = c, style = Stroke(width = (2.5f - p).dp.toPx()))
                    }
                }
                // A soft glow that grows with the voice.
                val glow = base * (1.9f + voice * 0.9f)
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.42f), Color.Transparent), center = c, radius = glow), radius = glow, center = c)
                // The orb: breathes while quiet, swells while someone talks.
                val r = base * (if (moving) breathe + voice * 0.24f else 1f)
                drawCircle(
                    Brush.radialGradient(listOf(lerpWhite(color, 0.28f), color), center = c - Offset(r * 0.35f, r * 0.35f), radius = r * 1.7f),
                    radius = r,
                    center = c,
                )
            }
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.13f))
        }
    }

    @Composable
    private fun Words(short: Boolean) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = if (short) 56.dp else 110.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val big = MaterialTheme.typography.headlineMedium.copy(
                fontSize = if (short) 22.sp else 28.sp,
                lineHeight = if (short) 28.sp else 34.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            when {
                phase == Phase.PROBLEM -> Text(problem, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 30.sp), color = Color.White, textAlign = TextAlign.Center)
                words.isNotBlank() -> Text(words, style = big, color = Color.White, textAlign = TextAlign.Center, maxLines = 4)
                phase == Phase.SPEAKING -> Unit
                question != null -> Text("Say your answer", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.6f), textAlign = TextAlign.Center)
                else -> {
                    Text("What should I do?", style = big.copy(fontWeight = FontWeight.Bold), color = Color.White, textAlign = TextAlign.Center)
                    if (!short) {
                        Text(
                            "Try “Turn on dark mode” or “Message Mom I’m on my way”",
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.6f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    /** Question mode, typed: a field for the answer. */
    @Composable
    private fun AnswerField() {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(29.dp)).background(Color.White.copy(alpha = 0.10f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(29.dp)).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (typed.isEmpty()) Text("Your answer", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.45f))
                BasicTextField(
                    value = typed,
                    onValueChange = { v ->
                        // Enter sends the answer (a hardware or soft keyboard may send it as a new line).
                        if (v.contains('\n')) {
                            typed = v.replace('\n', ' ').trim()
                            if (typed.isNotBlank()) reply(typed)
                        } else {
                            typed = v
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                    cursorBrush = SolidColor(C.Accent),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (typed.isNotBlank()) reply(typed.trim()) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Your answer" },
                )
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (typed.isNotBlank()) C.Accent else Color.White.copy(alpha = 0.15f))
                    .clickable(enabled = typed.isNotBlank(), role = Role.Button, onClickLabel = "Answer") { reply(typed.trim()) },
                contentAlignment = Alignment.Center,
            ) { Icon(GliderIcons.ArrowUp, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(20.dp)) }
        }
    }

    @Composable
    private fun Actions() {
        val asking = question != null
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (phase) {
                Phase.SPEAKING, Phase.LISTENING -> ButtonRow {
                    DarkButton("Type instead", GliderIcons.Keyboard, filled = false) { typeInstead() }
                    if (phase == Phase.LISTENING) DarkButton("Done", GliderIcons.Check, filled = true) { speech.stop() }
                }
                Phase.TYPING -> ButtonRow {
                    DarkButton("Stop task", GliderIcons.StopSquare, filled = false) { stopTask() }
                    if (speech.available) DarkButton("Speak instead", GliderIcons.Mic, filled = false) { begin() }
                }
                Phase.HEARD -> Spacer(Modifier.height(52.dp))
                Phase.PROBLEM -> ButtonRow {
                    if (asking) DarkButton("Stop task", null, filled = false) { stopTask() } else DarkButton("Close", null, filled = false) { close() }
                    val label = when (fix) {
                        Fix.RETRY -> "Try again"
                        Fix.APP_SETTINGS -> "Open settings"
                        Fix.ACCESSIBILITY -> "Turn on Glider"
                        Fix.OPEN_GLIDER -> "Open Glider"
                    }
                    DarkButton(label, null, filled = true) { runFix() }
                }
            }
            when {
                phase == Phase.PROBLEM && fix == Fix.RETRY -> Text(
                    "Type instead",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { typeInstead() }.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                phase == Phase.LISTENING && !asking -> Text("Tap anywhere else to cancel", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.5f))
                asking && (phase == Phase.LISTENING || phase == Phase.SPEAKING) -> Text(
                    "Stop task",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { stopTask() }.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                else -> Unit
            }
        }
    }

    /** Buttons side by side, wrapping onto a second line on narrow screens or with large text. */
    @Composable
    private fun ButtonRow(content: @Composable () -> Unit) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }

    @Composable
    private fun DarkButton(text: String, icon: ImageVector?, filled: Boolean, onClick: () -> Unit) {
        Row(
            Modifier.heightIn(min = 52.dp).clip(CircleShape)
                .background(if (filled) C.Accent else Color.White.copy(alpha = 0.12f))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
        }
    }
}

private fun lerpWhite(c: Color, t: Float) = Color(
    red = c.red + (1f - c.red) * t,
    green = c.green + (1f - c.green) * t,
    blue = c.blue + (1f - c.blue) * t,
    alpha = c.alpha,
)

/**
 * The phone's assistant gesture lands here when the user made Glider the digital assistant app.
 * It opens the listening screen only while Glider really holds that role, so another app cannot
 * use this entry to make Glider listen.
 */
class AssistEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val roles = getSystemService(RoleManager::class.java)
        val isAssistant = runCatching {
            roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        }.getOrDefault(false)
        if (isAssistant) {
            val service = GliderAccessibilityService.instance.value
            if (service != null) {
                service.startListening("assistant")
            } else {
                // Glider is off: show its main screen, which says how to turn it on.
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }
}
