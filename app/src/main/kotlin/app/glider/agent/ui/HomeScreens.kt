package app.glider.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.local.LocalModel
import app.glider.agent.local.ModelState
import app.glider.agent.local.ModelStore
import app.glider.agent.run.AgentController
import app.glider.agent.run.Names
import app.glider.agent.run.StepKind
import app.glider.agent.run.TaskRecord
import app.glider.agent.run.TaskStatus
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.voice.SpeechInput
import app.glider.core.llm.ProviderKind

private val SUGGESTIONS = listOf("Turn on dark mode", "Open YouTube", "Set an alarm for 7", "Message Mom “On my way”")

/** "9 s", "1.4 s", "0.3 s". */
fun seconds(ms: Long): String = when {
    ms < 10_000 -> "%.1f s".format(ms / 1000.0)
    else -> "${(ms + 500) / 1000} s"
}

fun meta(r: TaskRecord): String = when (r.status) {
    TaskStatus.DONE -> "Done · ${steps(r.actions)} · ${seconds(r.durationMs)}"
    TaskStatus.STOPPED -> "Stopped · ${steps(r.actions)}"
    TaskStatus.FAILED -> "Couldn’t finish · ${steps(r.actions)}"
    TaskStatus.RUNNING -> "Working…"
}

private fun steps(n: Int) = if (n == 1) "1 step" else "$n steps"

@Composable
fun HomeScreen(onSettings: () -> Unit, onTask: (Long) -> Unit, onAllTasks: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    val service by GliderAccessibilityService.instance.collectAsState()
    val state by AgentController.state.collectAsState()
    val history by GliderApp.history.tasks.collectAsState()
    val modelStates by ModelStore.states.collectAsState()
    var task by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    val kind = settings.providerKind
    val modelName = Names.model(settings.model(kind), kind)

    fun run(text: String, byVoice: Boolean = false) {
        val error = AgentController.start(text, byVoice)
        message = error
        if (error == null) {
            task = ""
            onStarted()
        }
    }

    val speech = remember {
        SpeechInput(
            context,
            onPartial = { task = it },
            onFinal = { task = it; run(it, byVoice = true) },
            onError = { message = it },
            onListening = { listening = it },
        )
    }
    DisposableEffect(Unit) { onDispose { speech.destroy() } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) speech.start() else message = "Glider needs the microphone to hear you."
    }

    GliderScreen(title = null, onBack = null) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GliderMark()
                    Text("Glider", style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp, letterSpacing = (-0.4).sp), color = C.Ink)
                }
                CircleIconButton(GliderIcons.Sliders, "Settings", onSettings)
            }
        }
        item {
            when {
                state.running -> Pill("Working · ${state.status}", C.AccentTint, C.AccentText, dot = C.Accent)
                service == null -> Pill(
                    "Glider is off · Turn it on", C.AmberTint, C.AmberText, dot = C.AmberText,
                    modifier = Modifier.clickable(role = Role.Button) { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                )
                kind == ProviderKind.ON_DEVICE && modelStates[LocalModel.of(settings.model(kind))] != ModelState.Ready -> Pill(
                    "Download ${LocalModel.of(settings.model(kind)).title} · Settings", C.AmberTint, C.AmberText, dot = C.AmberText,
                    modifier = Modifier.clickable(role = Role.Button) { onSettings() },
                )
                else -> Pill("Ready · $modelName" + if (kind == ProviderKind.ON_DEVICE) " on this phone" else "", C.SageTint, C.SageText, dot = C.Sage)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().raisedCard().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("What can I do for you?", style = MaterialTheme.typography.headlineMedium, color = C.Ink, modifier = Modifier.semantics { heading() })
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Cream).padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (task.isEmpty()) Text("Turn on dark mode and lower the brightness", style = MaterialTheme.typography.bodyLarge, color = C.Hint)
                    BasicTextField(
                        value = task,
                        onValueChange = { v ->
                            message = null
                            // Enter starts the task (a hardware or soft keyboard may send it as a new line).
                            if (v.contains('\n')) {
                                task = v.replace("\n", " ").trim()
                                if (task.isNotBlank() && !state.running) run(task)
                            } else {
                                task = v
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (task.isNotBlank() && !state.running) run(task) }),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = C.Ink),
                        cursorBrush = SolidColor(C.Accent),
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Task" },
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.size(52.dp).clip(CircleShape).background(if (listening) C.Accent else C.AccentTint)
                                .clickable(role = Role.Button, onClickLabel = if (listening) "Stop listening" else "Talk") {
                                    message = null
                                    if (listening) {
                                        speech.stop()
                                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                        speech.start()
                                    } else {
                                        askMic.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(GliderIcons.Mic, contentDescription = if (listening) "Stop listening" else "Talk", tint = if (listening) Color.White else C.Accent, modifier = Modifier.size(22.dp)) }
                        Text(if (listening) "Listening…" else "Tap to talk", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                    }
                    PrimaryButton("Go", onClick = { run(task) }, enabled = task.isNotBlank() && !state.running, height = 48.dp, trailing = GliderIcons.ArrowRight)
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Danger) }
            }
        }
        item {
            val gutter = LocalGutter.current
            LazyRow(Modifier.bleed(gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = gutter)) {
                items(SUGGESTIONS) { s ->
                    Box(
                        Modifier.height(40.dp).clip(CircleShape).background(C.Card).border(1.dp, C.Border, CircleShape)
                            .clickable(role = Role.Button) { task = s; message = null }.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(s, style = MaterialTheme.typography.labelMedium, color = C.Ink, maxLines = 1) }
                }
            }
        }
        if (settings.nicknames.isNotEmpty()) item { FavouritePeople(onStarted) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Recent", style = MaterialTheme.typography.titleMedium, color = C.Ink, modifier = Modifier.semantics { heading() })
                if (history.size > 3) LinkButton("See all", onAllTasks)
            }
        }
        item {
            Card {
                if (history.isEmpty()) {
                    Text(
                        "Your tasks will show up here, with every step Glider took.",
                        style = MaterialTheme.typography.bodyMedium, color = C.Muted,
                        modifier = Modifier.padding(18.dp),
                    )
                } else {
                    Column { history.take(3).forEachIndexed { i, r -> TaskRow(r, divider = i < minOf(3, history.size) - 1) { onTask(r.id) } } }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Fill).padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(GliderIcons.Shield, contentDescription = null, tint = C.Muted, modifier = Modifier.size(20.dp))
                val talk = settings.volumeShortcut.howToTalk()?.let { "To talk to it, $it. " } ?: ""
                val asks = when {
                    settings.askBeforeMessages && settings.askBeforeCalls -> "Glider asks before it sends or calls, and never pays or deletes anything."
                    settings.askBeforeMessages -> "Glider asks before it sends, calls when you ask it to, and never pays or deletes anything."
                    settings.askBeforeCalls -> "Glider asks before it calls, sends when you ask it to, and never pays or deletes anything."
                    else -> "Glider sends and calls only when you ask it to, and never pays or deletes anything."
                }
                Text(
                    "$asks ${talk}To stop it, tap Stop or press Volume Down twice.",
                    style = MaterialTheme.typography.bodySmall, color = C.Body,
                )
            }
        }
    }
}

@Composable
fun TaskRow(r: TaskRecord, divider: Boolean, onClick: () -> Unit) {
    val (bg, tint, icon) = statusLook(r.status)
    ListRow(
        title = r.task,
        subtitle = meta(r),
        onClick = onClick,
        divider = divider,
        leading = { IconTile(icon, bg, tint, round = true) },
    )
}

fun statusLook(s: TaskStatus): Triple<Color, Color, ImageVector> = when (s) {
    TaskStatus.DONE -> Triple(C.SageTint, C.Sage, GliderIcons.Check)
    TaskStatus.STOPPED -> Triple(C.Fill, C.Muted, GliderIcons.StopSquare)
    TaskStatus.FAILED -> Triple(C.AccentTint, C.Danger, GliderIcons.Alert)
    TaskStatus.RUNNING -> Triple(C.AccentTint, C.Accent, GliderIcons.Again)
}

@Composable
fun AllTasksScreen(onBack: () -> Unit, onTask: (Long) -> Unit) {
    val history by GliderApp.history.tasks.collectAsState()
    GliderScreen("Recent tasks", onBack) {
        item {
            Card {
                if (history.isEmpty()) {
                    Text("No tasks yet.", style = MaterialTheme.typography.bodyMedium, color = C.Muted, modifier = Modifier.padding(18.dp))
                } else {
                    Column { history.forEachIndexed { i, r -> TaskRow(r, divider = i < history.size - 1) { onTask(r.id) } } }
                }
            }
        }
        item { Text("Recent tasks are kept only on this phone.", style = MaterialTheme.typography.bodySmall, color = C.Muted, modifier = Modifier.padding(start = 4.dp)) }
    }
}

private fun stepLook(kind: StepKind): Triple<Color, Color, ImageVector> = when (kind) {
    StepKind.LOOK -> Triple(C.Fill, C.Body, GliderIcons.Eye)
    StepKind.OPEN -> Triple(C.Fill, C.Body, GliderIcons.App)
    StepKind.TAP -> Triple(C.Fill, C.Body, GliderIcons.Tap)
    StepKind.TYPE -> Triple(C.Fill, C.Body, GliderIcons.Keyboard)
    StepKind.SCROLL -> Triple(C.Fill, C.Body, GliderIcons.Scroll)
    StepKind.NAV -> Triple(C.Fill, C.Body, GliderIcons.Back)
    StepKind.ASK -> Triple(C.AccentTint, C.AccentText, GliderIcons.Shield)
    StepKind.REFUSED -> Triple(C.AccentTint, C.Danger, GliderIcons.Shield)
    StepKind.SAY -> Triple(C.Fill, C.Body, GliderIcons.Message)
    StepKind.QUESTION -> Triple(C.SageTint, C.Sage, GliderIcons.Message)
    StepKind.CHECK -> Triple(C.SageTint, C.Sage, GliderIcons.Check)
    StepKind.STOP -> Triple(C.Fill, C.Muted, GliderIcons.StopSquare)
    StepKind.FAIL -> Triple(C.AccentTint, C.Danger, GliderIcons.Alert)
}

@Composable
fun TaskScreen(id: Long, onBack: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val history by GliderApp.history.tasks.collectAsState()
    val r = history.firstOrNull { it.id == id }
    var details by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    GliderScreen(title = null, onBack = onBack) {
        if (r == null) {
            item { Text("This task is no longer saved.", style = MaterialTheme.typography.bodyMedium, color = C.Muted) }
            return@GliderScreen
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(r.task, style = MaterialTheme.typography.headlineMedium, color = C.Ink, modifier = Modifier.semantics { heading() })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val (bg, tint, icon) = statusLook(r.status)
                    val label = when (r.status) {
                        TaskStatus.DONE -> "Done in ${seconds(r.durationMs)}"
                        TaskStatus.STOPPED -> "Stopped"
                        TaskStatus.FAILED -> "Couldn’t finish"
                        TaskStatus.RUNNING -> "Working"
                    }
                    Pill(label, bg, if (r.status == TaskStatus.DONE) C.SageText else tint, icon = icon)
                    Pill("${steps(r.actions)} · ${r.model}", C.Fill, C.Body)
                }
            }
        }
        item {
            Card(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 4.dp)) {
                Column {
                    r.steps.forEachIndexed { i, s ->
                        val (bg, tint, icon) = stepLook(s.kind)
                        val last = i == r.steps.size - 1
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxWidth().drawBehind {
                                if (!last) {
                                    val x = 18.dp.toPx()
                                    drawLine(C.CardBorder, Offset(x, 40.dp.toPx()), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                                }
                            },
                        ) {
                            IconTile(icon, bg, tint, round = true)
                            Row(Modifier.weight(1f).padding(top = 7.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(s.title, style = MaterialTheme.typography.titleSmall, color = C.Ink)
                                    if (s.detail.isNotBlank()) Text(s.detail, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                                }
                                Text(seconds(s.ms), style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = C.Muted)
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Run again", onClick = {
                    val error = AgentController.start(r.task)
                    message = error
                    if (error == null) onStarted()
                }, modifier = Modifier.weight(1f), height = 50.dp)
                SecondaryButton("Share steps", onClick = {
                    val text = buildString {
                        appendLine("Glider: ${r.task} (${meta(r)})")
                        r.steps.forEach { appendLine("• ${it.title}" + if (it.detail.isNotBlank()) " — ${it.detail}" else "") }
                    }
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(send, "Share steps"))
                }, modifier = Modifier.weight(1f), height = 50.dp, leading = GliderIcons.Share)
            }
        }
        message?.let { m -> item { Text(m, style = MaterialTheme.typography.bodySmall, color = C.Danger) } }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Fill)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { details = !details }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(GliderIcons.Code, contentDescription = null, tint = C.Muted, modifier = Modifier.size(18.dp))
                    Text("Details for developers", style = MaterialTheme.typography.labelMedium, color = C.Body, modifier = Modifier.weight(1f))
                    Icon(if (details) GliderIcons.ChevronDown else GliderIcons.ChevronRight, contentDescription = null, tint = C.Muted, modifier = Modifier.size(18.dp))
                }
                if (details) {
                    Text(
                        r.log.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp),
                        color = C.Body,
                        overflow = TextOverflow.Visible,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    )
                }
            }
        }
    }
}
