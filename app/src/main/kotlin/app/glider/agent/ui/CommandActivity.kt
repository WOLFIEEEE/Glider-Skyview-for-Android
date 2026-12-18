package app.glider.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.run.Names
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.ui.theme.GliderTheme
import app.glider.agent.voice.SpeechInput

private val QUICK = listOf("Turn on Wi-Fi", "Open Camera", "Call Mom", "Set a 10 min timer")

/** The quick prompt the bubble opens: a sheet at the bottom of the screen to type or say a task. */
class CommandActivity : ComponentActivity() {
    companion object {
        const val EXTRA_VOICE = "voice"

        /** True while the quick prompt is in front. */
        @Volatile var inFront = false
            private set
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val voice = intent.getBooleanExtra(EXTRA_VOICE, false)
        AgentController.prewarm()
        setContent {
            GliderTheme {
                Sheet(startWithVoice = voice, onRun = { task, voice -> run(task, voice) }, onClose = { finish() }, onChange = {
                    startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "model").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                })
            }
        }
        // A floating window is sized when its content is set, so size it after: a full-width sheet
        // at the bottom that draws under the navigation bar (the sheet pads itself for it).
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        GliderAccessibilityService.instance.value?.overlay?.appOpen(true)
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        GliderAccessibilityService.instance.value?.overlay?.appOpen(false)
    }

    private fun run(task: String, byVoice: Boolean = false): String? {
        val error = AgentController.start(task, byVoice)
        if (error == null) finish()
        return error
    }
}

@Composable
private fun Sheet(startWithVoice: Boolean, onRun: (String, Boolean) -> String?, onClose: () -> Unit, onChange: () -> Unit) {
    val context = LocalContext.current
    val state by AgentController.state.collectAsState()
    var text by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val settings = GliderApp.settings
    val kind = settings.providerKind

    val speech = remember {
        SpeechInput(
            context,
            onPartial = { text = it },
            onFinal = { final ->
                text = final
                message = onRun(final, true)
            },
            onError = { message = it },
            onListening = { listening = it },
        )
    }
    DisposableEffect(Unit) { onDispose { speech.destroy() } }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) speech.start() else message = "Glider needs the microphone to hear you."
    }
    fun listen() {
        message = null
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) speech.start() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(Unit) {
        if (startWithVoice && speech.available) listen() else runCatching { focus.requestFocus() }
    }

    // Full width on phones; on tablets and in landscape a card in the middle, no wider than a phone.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
    Column(
        Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
            .background(C.Card)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).width(40.dp).height(5.dp).clip(CircleShape).background(Color(0xFFE2D8CD)))

        if (state.running) {
            Text("Glider is working", style = MaterialTheme.typography.headlineSmall, color = C.Ink, modifier = Modifier.semantics { heading() })
            Text("${state.task}\n${state.status}", style = MaterialTheme.typography.bodyMedium, color = C.Body)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Close", onClose, Modifier.weight(1f), height = 50.dp)
                PrimaryButton("Stop", onClick = { AgentController.stop("You tapped Stop.") }, modifier = Modifier.weight(1f), height = 50.dp, leading = GliderIcons.StopSquare)
            }
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GliderMark(30.dp)
            Text("What should I do?", style = MaterialTheme.typography.headlineSmall, color = C.Ink, modifier = Modifier.semantics { heading() })
        }

        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(29.dp)).background(C.Cream)
                .border(1.dp, C.Border, RoundedCornerShape(29.dp)).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) Text(if (listening) "Listening…" else "Type or tap the mic", style = MaterialTheme.typography.bodyLarge, color = C.Hint)
                BasicTextField(
                    value = text,
                    onValueChange = { v ->
                        message = null
                        // Enter starts the task (a hardware or soft keyboard may send it as a new line).
                        if (v.contains('\n')) {
                            text = v.replace("\n", " ").trim()
                            if (text.isNotBlank()) message = onRun(text, false)
                        } else {
                            text = v
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = C.Ink),
                    cursorBrush = SolidColor(C.Accent),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) message = onRun(text, false) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Task" },
                )
            }
            if (speech.available) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(if (listening) C.Accent else C.AccentTint)
                        .clickable(role = Role.Button, onClickLabel = if (listening) "Stop listening" else "Talk") { if (listening) speech.stop() else listen() },
                    contentAlignment = Alignment.Center,
                ) { Icon(GliderIcons.Mic, contentDescription = if (listening) "Stop listening" else "Talk", tint = if (listening) Color.White else C.Accent, modifier = Modifier.size(20.dp)) }
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (text.isNotBlank()) C.Accent else C.Border)
                    .clickable(enabled = text.isNotBlank(), role = Role.Button, onClickLabel = "Go") { message = onRun(text, false) },
                contentAlignment = Alignment.Center,
            ) { Icon(GliderIcons.ArrowUp, contentDescription = "Go", tint = Color.White, modifier = Modifier.size(20.dp)) }
        }

        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Danger) }

        LazyRow(Modifier.bleed(20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
            items(QUICK) { s ->
                Box(
                    Modifier.height(38.dp).clip(CircleShape).background(C.Fill)
                        .clickable(role = Role.Button) { text = s; message = null }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(s, style = MaterialTheme.typography.labelMedium, color = C.Ink, maxLines = 1) }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Using ${Names.model(settings.model(kind), kind)}",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = C.Muted,
                modifier = Modifier.weight(1f),
            )
            LinkButton("Change", onChange)
        }
    }
    }
}
