package app.glider.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.glider.agent.local.LocalModel
import app.glider.agent.local.ModelState
import app.glider.agent.local.ModelStore
import app.glider.agent.local.OnDeviceEngine
import app.glider.agent.local.PhoneCheck
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import kotlinx.coroutines.launch

/** The "On this phone (beta)" part of the model screen: pick, check, download, test, delete. */
@Composable
fun OnDeviceSection(selected: LocalModel, onSelect: (LocalModel) -> Unit) {
    val context = LocalContext.current
    val states by ModelStore.states.collectAsState()
    // Re-read memory and free space whenever a download changes.
    val phone = remember(states) { PhoneCheck.of(context) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Beta", C.AmberTint, C.AmberText)
            Text("For simple tasks", style = MaterialTheme.typography.labelMedium, color = C.Body)
        }
        Text(
            "Gemma 4 runs on your phone: no key, no internet, and nothing about your task leaves the phone. " +
                "It handles simple tasks, like opening an app, changing a setting or a short message, more slowly " +
                "and less reliably than a cloud model. It uses battery and memory while it works.",
            style = MaterialTheme.typography.bodySmall, color = C.Body,
        )
        Card(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(GliderIcons.Chip)
                Column {
                    Text("This phone", style = MaterialTheme.typography.titleSmall, color = C.Ink)
                    Text(
                        "${phone.ramGb} GB memory · ${phone.freeText} free · " + if (phone.is64Bit) "64-bit" else "not 64-bit",
                        style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    )
                }
            }
        }
        LocalModel.entries.forEach { m ->
            ModelOption(m, m == selected, states[m] ?: ModelState.Missing, phone) { onSelect(m) }
        }
        Text(
            "Downloads come from Google's Gemma 4 models on Hugging Face (Apache 2.0), over Wi-Fi only, and are " +
                "checked before use. Only Glider can read them; uninstalling Glider removes them.",
            style = MaterialTheme.typography.bodySmall, color = C.Muted,
        )
    }
}

@Composable
private fun ModelOption(m: LocalModel, selected: Boolean, state: ModelState, phone: PhoneCheck, onSelect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var speed by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val fit = phone.fit(m)

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(if (selected) C.AccentWash else C.Card)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = C.Accent, unselectedColor = C.Muted))
            Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(m.title, style = MaterialTheme.typography.titleSmall, color = C.Ink)
                Text("${m.note} ${m.sizeText} download; runs well with ${m.recommendedRamGb} GB memory.", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                val (fitText, fitColor) = when (fit) {
                    PhoneCheck.Fit.GOOD -> "Good fit for this phone." to C.SageText
                    PhoneCheck.Fit.SLOW -> "This phone has ${phone.ramGb} GB memory: expect it to be slow, and other apps may close while it works." to C.AmberText
                    PhoneCheck.Fit.TOO_WEAK ->
                        (if (!phone.is64Bit) "This phone is not 64-bit, so ${m.title} cannot run on it."
                        else "This phone has only ${phone.ramGb} GB memory: ${m.title} will probably not run, or will be very slow.") to C.Danger
                }
                Text(fitText, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = fitColor)
            }
        }
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                ModelState.Missing, is ModelState.Failed -> {
                    if (state is ModelState.Failed) Text(state.message, style = MaterialTheme.typography.bodySmall, color = C.Danger)
                    val room = phone.hasRoomFor(m)
                    if (!room) {
                        Text("Needs ${m.sizeText} free and some room to spare; this phone has ${phone.freeText}.", style = MaterialTheme.typography.bodySmall, color = C.Danger)
                    }
                    PrimaryButton(
                        if (fit == PhoneCheck.Fit.TOO_WEAK) "Download anyway (${m.sizeText})" else "Download ${m.sizeText} on Wi-Fi",
                        onClick = { problem = ModelStore.download(m); if (problem == null) onSelect() },
                        enabled = room && phone.is64Bit,
                        height = 46.dp,
                    )
                }
                is ModelState.Downloading -> {
                    val fraction = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { fraction }, color = C.Accent, trackColor = C.Fill, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "%.1f of %.1f GB".format(state.done / 1e9, state.total / 1e9) + when {
                                state.waitingForWifi -> " · waiting for Wi-Fi with working internet"
                                state.retrying -> " · retrying"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall, color = C.Body, modifier = Modifier.weight(1f),
                        )
                        LinkButton("Cancel", { ModelStore.cancel(m) }, color = C.Body)
                    }
                }
                is ModelState.Checking -> {
                    val fraction = (state.done.toFloat() / state.total).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { fraction }, color = C.Sage, trackColor = C.Fill, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                    Text("Checking the download…", style = MaterialTheme.typography.bodySmall, color = C.Body)
                }
                ModelState.Ready -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Pill("On this phone", C.SageTint, C.SageText, icon = GliderIcons.Check)
                        LinkButton(if (testing) "Testing…" else "Test speed", {
                            if (!testing) {
                                testing = true
                                speed = null
                                scope.launch {
                                    speed = runCatching { OnDeviceEngine.speedTest(context, m) }.fold(
                                        { s ->
                                            (s.loadMs?.let { "Loaded on the ${s.backend} in %.1f s. ".format(it / 1000.0) } ?: "Already loaded, on the ${s.backend}. ") +
                                                "A short reply took %.1f s.".format(s.replyMs / 1000.0)
                                        },
                                        { "It did not run on this phone: ${it.message}" },
                                    )
                                    testing = false
                                }
                            }
                        })
                        LinkButton("Delete", { confirmDelete = true }, color = C.Danger)
                    }
                    if (testing) {
                        Text("Loading the model. The first time can take a minute or more.", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                    }
                    speed?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Body) }
                }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Danger) }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${m.title}?") },
            text = { Text("This frees ${m.sizeText}. You can download it again later.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; ModelStore.delete(m) }) { Text("Delete", color = C.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep", color = C.Body) } },
        )
    }
}
