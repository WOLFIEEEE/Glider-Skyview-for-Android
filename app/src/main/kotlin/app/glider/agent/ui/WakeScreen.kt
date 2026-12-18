package app.glider.agent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.glider.agent.GliderApp
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.wake.WakeModel
import app.glider.agent.wake.WakeModelState
import app.glider.agent.wake.WakeModels
import app.glider.agent.wake.WakeService
import app.glider.core.wake.WakeWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model
import org.vosk.Recognizer

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(settings.wakeWordOn) }
    var name by remember { mutableStateOf(settings.wakeName) }
    var model by remember { mutableStateOf(WakeModel.of(settings.wakeModel)) }
    var heard by remember { mutableStateOf(settings.wakeHeard) }
    var sensitivity by remember { mutableStateOf(settings.wakeSensitivity) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val states by WakeModels.states.collectAsState()
    val status by WakeService.status.collectAsState()
    val modelState = states[model] ?: WakeModels.state(context, model)
    val ready = modelState == WakeModelState.Ready

    /** Applies a change to a running listener by restarting it with the new settings. */
    fun restart() {
        WakeService.stop(context)
        if (settings.wakeWordOn) WakeService.start(context)
    }

    var pendingOn by remember { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (pendingOn) {
            pendingOn = false
            settings.wakeWordOn = true
            on = true
            WakeService.start(context)
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) message = "Glider needs the microphone to hear its name."
        else if (pendingOn) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun turnOn() {
        pendingOn = true
        when {
            !granted(context, Manifest.permission.RECORD_AUDIO) -> askMic.launch(Manifest.permission.RECORD_AUDIO)
            Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS) -> askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> {
                pendingOn = false
                settings.wakeWordOn = true
                on = true
                WakeService.start(context)
            }
        }
    }

    DisposableEffect(Unit) { onDispose { WakeService.setupInProgress = false } }

    GliderScreen("Hey ${name.ifBlank { "Glider" }}", onBack) {
        item {
            Text(
                "Say Glider’s name to start it, like holding Volume Up. A small speech model on this phone listens for the name only: nothing is recorded, kept or sent anywhere.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card {
                Column {
                    ListRow(
                        "Listen for “Hey ${name.ifBlank { "Glider" }}”",
                        when {
                            !ready -> "Download the speech model first (below)"
                            !on -> "Off"
                            status == WakeService.Status.LISTENING -> "Listening now"
                            status == WakeService.Status.PAUSED -> "Paused: screen off or locked, a call, or Glider busy"
                            else -> "Starting…"
                        },
                        GliderIcons.Speaker, divider = false,
                        trailing = {
                            GliderSwitch(on, { want ->
                                if (!ready) {
                                    message = "Download the speech model first."
                                } else if (want) {
                                    turnOn()
                                } else {
                                    on = false
                                    settings.wakeWordOn = false
                                    WakeService.stop(context)
                                }
                            }, "Listen for the name")
                        },
                    )
                }
            }
            Text(
                "While it is on, a notification shows and Android shows its microphone dot. It pauses with the screen off or locked, during calls, and while Glider is talking or working. It uses some battery while the screen is on.",
                style = MaterialTheme.typography.bodySmall, color = C.Muted, modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Its name")
            GliderField(name, { name = it.take(24) }, "Glider answers to", placeholder = "Glider, Jarvis, सखी")
            LinkButton("Save the name", {
                settings.wakeName = name
                name = settings.wakeName
                restart()
                message = "Glider now answers to “${settings.wakeName}” and “Hey ${settings.wakeName}”. Record it below so it knows your voice."
            })
        } }
        item { Column {
            SectionLabel("You will say it in")
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (m in WakeModel.entries) {
                        ChoiceRow(m.title, "${m.sizeText} download, once", model == m) {
                            model = m
                            settings.wakeModel = m.name
                            heard = emptySet()
                            settings.wakeHeard = emptySet()
                            restart()
                        }
                    }
                }
            }
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (val st = modelState) {
                    WakeModelState.Missing -> PrimaryButton("Download ${model.title} (${model.sizeText})", { WakeModels.download(context, model) }, Modifier.fillMaxWidth())
                    is WakeModelState.Downloading -> {
                        val f = (st.done.toFloat() / st.total).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { f }, color = C.Sage, trackColor = C.Fill, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                        Text("%.0f of %s".format(st.done / 1e6, model.sizeText), style = MaterialTheme.typography.bodySmall, color = C.Body)
                        LinkButton("Cancel", { WakeModels.cancel(model) }, color = C.Danger)
                    }
                    WakeModelState.Unpacking -> Text("Checking and unpacking…", style = MaterialTheme.typography.bodySmall, color = C.Body)
                    WakeModelState.Ready -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("On this phone", C.SageTint, C.SageText, icon = GliderIcons.Check)
                        LinkButton("Delete", {
                            on = false
                            settings.wakeWordOn = false
                            WakeService.stop(context)
                            WakeModels.delete(context, model)
                        }, color = C.Danger)
                    }
                    is WakeModelState.Failed -> {
                        Text(st.message, style = MaterialTheme.typography.bodySmall, color = C.Danger)
                        PrimaryButton("Try again", { WakeModels.download(context, model) }, Modifier.fillMaxWidth())
                    }
                }
                Text(
                    "From alphacephei.com (Vosk, Apache 2.0). Glider checks it against its published fingerprint before using it.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                )
            }
        } }
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Teach it your voice")
            Text(
                "Say “Hey ${settings.wakeName}” after tapping Record, three times. Glider remembers how the model hears you, so it wakes more reliably.",
                style = MaterialTheme.typography.bodySmall, color = C.Body,
            )
            if (heard.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    heard.forEach { Pill("“$it”", C.Fill, C.Body) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(busy ?: "Record (${minOf(heard.size + 1, 3)} of 3)", {
                    if (busy != null || !ready) return@SecondaryButton
                    if (!granted(context, Manifest.permission.RECORD_AUDIO)) {
                        askMic.launch(Manifest.permission.RECORD_AUDIO)
                        return@SecondaryButton
                    }
                    busy = "Listening… say it now"
                    scope.launch {
                        val text = withContext(Dispatchers.IO) { recordOnce(context, model) }
                        busy = null
                        if (text.isNullOrBlank()) {
                            message = "Didn’t catch that. Try again, a little closer to the phone."
                        } else {
                            heard = (heard + text).toList().takeLast(5).toSet()
                            settings.wakeHeard = heard
                            message = "Heard “$text”."
                            restart()
                        }
                    }
                }, leading = GliderIcons.Mic)
                if (heard.isNotEmpty()) LinkButton("Clear recordings", { heard = emptySet(); settings.wakeHeard = emptySet(); restart() })
                SecondaryButton("Try it", {
                    if (busy != null || !ready) return@SecondaryButton
                    if (!granted(context, Manifest.permission.RECORD_AUDIO)) {
                        askMic.launch(Manifest.permission.RECORD_AUDIO)
                        return@SecondaryButton
                    }
                    busy = "Say “Hey ${settings.wakeName}”…"
                    scope.launch {
                        val hit = withContext(Dispatchers.IO) { tryOnce(context, model) }
                        busy = null
                        message = if (hit != null) "It heard “$hit”. That would start Glider." else "It did not hear the name in 8 seconds. Record it again, or choose “Wakes more easily”."
                    }
                })
            }
        } }
        item { Column {
            SectionLabel("How easily it wakes")
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(0 to ("Only when sure" to "Fewer false starts; say the name clearly."), 1 to ("Balanced" to "Recommended."), 2 to ("Wakes more easily" to "For a quiet voice; may start by mistake now and then."))
                        .forEach { (level, label) ->
                            ChoiceRow(label.first, label.second, sensitivity == level) {
                                sensitivity = level
                                settings.wakeSensitivity = level
                                restart()
                            }
                        }
                }
            }
        } }
        message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Body) } }
    }
}

private fun granted(context: Context, permission: String) =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private const val RATE = 16_000

/** Runs [block] with the microphone for at most [ms], feeding 0.1 s chunks to it until it returns true. */
@SuppressLint("MissingPermission") // the caller checked RECORD_AUDIO
private fun withMic(ms: Long, block: (ShortArray, Int) -> Boolean) {
    WakeService.setupInProgress = true
    Thread.sleep(500) // let a running listener free the microphone
    val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2)
    val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
    try {
        if (record.state != AudioRecord.STATE_INITIALIZED) return
        record.startRecording()
        val chunk = ShortArray(RATE / 10)
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            val n = record.read(chunk, 0, chunk.size)
            if (n > 0 && block(chunk, n)) break
        }
    } finally {
        runCatching { record.stop() }
        record.release()
        WakeService.setupInProgress = false
    }
}

/** What the model hears the user say, with its whole vocabulary: words it knows, for the grammar. */
private fun recordOnce(context: Context, m: WakeModel): String? {
    val model = runCatching { Model(WakeModels.dir(context, m).path) }.getOrNull() ?: return null
    return try {
        Recognizer(model, RATE.toFloat()).use { rec ->
            var text = ""
            withMic(3_500) { chunk, n ->
                if (rec.acceptWaveForm(chunk, n)) {
                    text = WakeWords.text(rec.result)
                    text.isNotEmpty()
                } else {
                    false
                }
            }
            text.ifEmpty { WakeWords.text(rec.finalResult) }.takeIf { it.isNotEmpty() }
        }
    } finally {
        model.close()
    }
}

/** Listens like the real listener for up to 8 seconds; the phrase it heard, or null. */
private fun tryOnce(context: Context, m: WakeModel): String? {
    val s = GliderApp.settings
    val model = runCatching { Model(WakeModels.dir(context, m).path) }.getOrNull() ?: return null
    val phrases = WakeWords.phrases(s.wakeName, s.wakeHeard, m.hindi)
    val minConf = WakeWords.minConfidence(s.wakeSensitivity)
    return try {
        Recognizer(model, RATE.toFloat(), WakeWords.grammar(phrases)).use { rec ->
            rec.setWords(true)
            var hit: String? = null
            withMic(8_000) { chunk, n ->
                if (rec.acceptWaveForm(chunk, n)) hit = WakeWords.detect(rec.result, phrases, minConf)
                hit != null
            }
            hit
        }
    } finally {
        model.close()
    }
}
