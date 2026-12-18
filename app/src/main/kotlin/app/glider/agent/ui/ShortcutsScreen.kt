package app.glider.agent.ui

import app.glider.agent.voice.SpokenLanguage
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.settings.TalkBack
import app.glider.core.input.VolumeShortcut

/** "Hold Volume Up to talk", for Settings and Home. */
fun VolumeShortcut.howToTalk(): String? = when (this) {
    VolumeShortcut.HOLD -> "hold Volume Up"
    VolumeShortcut.DOUBLE_PRESS -> "press Volume Up twice"
    VolumeShortcut.OFF -> null
}

/** True when the user made Glider the phone's digital assistant app. */
fun isAssistant(context: Context): Boolean = runCatching {
    val roles = context.getSystemService(RoleManager::class.java)
    roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)
}.getOrDefault(false)

/**
 * Opens Android's page for Glider's accessibility service, where its shortcut is chosen; that page
 * has no public action on every version, so the Accessibility list is the fallback.
 */
private fun openAccessibilityPage(context: Context) {
    val details = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
        .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(context, GliderAccessibilityService::class.java).flattenToString())
    runCatching { context.startActivity(details) }
        .recoverCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
}

@Composable
private fun VolumeChoice(title: String, note: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) C.AccentWash else C.Card)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = C.Accent, unselectedColor = C.Muted))
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = C.Ink)
            Text(note, style = MaterialTheme.typography.bodySmall, color = C.Muted)
        }
    }
}

@Composable
fun ShortcutsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    val service by GliderAccessibilityService.instance.collectAsState()
    var volume by remember { mutableStateOf(settings.volumeShortcut) }
    var assistant by remember { mutableStateOf(isAssistant(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var talkBack by remember { mutableStateOf(settings.talkBack) }
    var speed by remember { mutableStateOf(settings.voiceSpeed) }
    var language by remember { mutableStateOf(SpokenLanguage.of(settings.speechLanguage)) }
    var patient by remember { mutableStateOf(settings.patientListening) }
    var brightnessOk by remember { mutableStateOf(app.glider.agent.access.PhoneControls.canChangeBrightness(context)) }
    var pickLanguage by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        assistant = isAssistant(context) // the user may have just changed it in Android's settings
        brightnessOk = app.glider.agent.access.PhoneControls.canChangeBrightness(context)
        onPauseOrDispose { }
    }

    fun pick(v: VolumeShortcut) {
        volume = v
        settings.volumeShortcut = v
    }

    GliderScreen("Voice and shortcuts", onBack) {
        item {
            Text(
                "Start Glider without opening it. A glowing circle shows that Glider is listening; say your task and it starts.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Column {
                SectionLabel("Language you speak")
                Card {
                    Column {
                        ListRow(
                            language?.let { "${it.native} · ${it.english}" } ?: "Phone’s language",
                            "Glider listens for it and answers in it",
                            icon = GliderIcons.Mic,
                            onClick = { pickLanguage = true },
                        )
                        ListRow(
                            "Wait longer when I pause", "For people who stop to think mid-sentence", GliderIcons.Pause,
                            trailing = { GliderSwitch(patient, { patient = it; settings.patientListening = it }, "Wait longer when I pause") },
                        )
                        ListRow(
                            "Brightness by voice",
                            if (brightnessOk) "On: “brighter” and “dimmer” work" else "Allow it so “brighter” and “dimmer” work",
                            GliderIcons.Eye,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:" + context.packageName)),
                                    )
                                }
                            },
                            divider = false,
                            trailing = { Pill(if (brightnessOk) "On" else "Allow", if (brightnessOk) C.SageTint else C.AccentTint, if (brightnessOk) C.SageText else C.AccentText) },
                        )
                    }
                }
                Text(
                    "Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Kannada, Malayalam, Punjabi, Odia and Urdu work, and so does mixing in English. Your phone’s speech recognizer does the listening: Google’s works for all of these; for some, Android asks to download the language once.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
        }
        item {
            Column {
                SectionLabel("Glider’s voice")
                Card(padding = PaddingValues(6.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        VolumeChoice("When I speak to it", "Answers out loud when you used your voice. Recommended.", talkBack == TalkBack.WHEN_SPOKEN) {
                            talkBack = TalkBack.WHEN_SPOKEN; settings.talkBack = TalkBack.WHEN_SPOKEN
                        }
                        VolumeChoice("Always", "Also when you typed the task.", talkBack == TalkBack.ALWAYS) {
                            talkBack = TalkBack.ALWAYS; settings.talkBack = TalkBack.ALWAYS
                        }
                        VolumeChoice("Never", "Glider shows its replies and questions without speaking.", talkBack == TalkBack.OFF) {
                            talkBack = TalkBack.OFF; settings.talkBack = TalkBack.OFF
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Speed", style = MaterialTheme.typography.labelMedium, color = C.Body, modifier = Modifier.padding(start = 4.dp, end = 4.dp))
                    for ((label, value) in listOf("Slower" to 0.85f, "Normal" to 1f, "Faster" to 1.2f)) {
                        val on = speed == value
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (on) C.AccentText else C.Body,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) C.AccentTint else C.Fill)
                                .selectable(selected = on, role = Role.RadioButton) { speed = value; settings.voiceSpeed = value }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
                LinkButton("Hear Glider’s voice", {
                    GliderApp.voice.speak("Hi, I’m Glider. Tell me what you need, and I’ll take care of it.")
                }, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "Glider uses your phone’s own voices and picks one for the language of each reply. When something is unclear, it asks you a short question and listens for the answer.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
            }
        }
        item {
            Column {
                SectionLabel("Volume Up button")
                Card(padding = PaddingValues(6.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        VolumeChoice("Hold Volume Up", "Hold for half a second. A short press still changes the volume.", volume == VolumeShortcut.HOLD) { pick(VolumeShortcut.HOLD) }
                        VolumeChoice("Press Volume Up twice", "Two quick presses. One press changes the volume a moment later.", volume == VolumeShortcut.DOUBLE_PRESS) { pick(VolumeShortcut.DOUBLE_PRESS) }
                        VolumeChoice("Off", "Volume Up only changes the volume.", volume == VolumeShortcut.OFF) { pick(VolumeShortcut.OFF) }
                    }
                }
                Text(
                    "Works while the screen is on and unlocked, and not during calls or while Glider is working.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
        }
        item {
            Column {
                SectionLabel("Android’s shortcuts")
                Card {
                    Column {
                        ListRow(
                            "Hold both volume keys",
                            "Or the accessibility button. Turn it on in Android’s settings.",
                            GliderIcons.Person,
                            onClick = { openAccessibilityPage(context) },
                        )
                        ListRow(
                            "Make Glider your assistant",
                            "Then hold Power, swipe up from a corner, or hold Home.",
                            GliderIcons.Bolt,
                            onClick = { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) },
                            divider = false,
                            trailing = {
                                Pill(if (assistant) "On" else "Off", if (assistant) C.SageTint else C.Fill, if (assistant) C.SageText else C.Body, dot = if (assistant) C.Sage else null)
                            },
                        )
                    }
                }
                Text(
                    "Making Glider your assistant replaces your current one, like Google Assistant or Gemini, for those gestures. Glider ignores the screen details Android offers assistants.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Fill).padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(GliderIcons.Info, contentDescription = null, tint = C.Muted, modifier = Modifier.size(20.dp))
                Text(
                    "Why not double-press Power? Android keeps that for the camera or wallet, so no app can use it. Holding Power works once Glider is your assistant, on phones set to open the assistant that way.",
                    style = MaterialTheme.typography.bodySmall, color = C.Body,
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Try it now", onClick = {
                    val s = service
                    if (s == null) message = "Turn on Glider in Accessibility settings first." else s.startListening("settings")
                }, modifier = Modifier.fillMaxWidth(), leading = GliderIcons.Mic)
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Danger) }
            }
        }
    }

    if (pickLanguage) {
        AlertDialog(
            onDismissRequest = { pickLanguage = false },
            title = { Text("Language you speak") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    VolumeChoice("Phone’s language", "Whatever your phone is set to.", language == null) {
                        language = null; settings.speechLanguage = ""; pickLanguage = false
                    }
                    for (l in SpokenLanguage.entries) {
                        VolumeChoice(l.native, l.note, language == l) {
                            language = l; settings.speechLanguage = l.tag; pickLanguage = false
                            // Marwari comes with a starter phrasebook to check, once.
                            if (l == SpokenLanguage.MARWARI && !settings.marwariStarterAdded) {
                                val have = settings.phrases.map { it.kind to it.said.first() }.toSet()
                                settings.phrases = settings.phrases + app.glider.core.phrases.MarwariStarter.all.filter { (it.kind to it.said.first()) !in have }
                                settings.marwariStarterAdded = true
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickLanguage = false }) { Text("Close", color = C.Body) } },
        )
    }
}
