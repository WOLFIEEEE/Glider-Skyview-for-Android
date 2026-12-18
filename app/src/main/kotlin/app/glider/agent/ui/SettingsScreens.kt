package app.glider.agent.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.glider.agent.BuildConfig
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.run.Names
import app.glider.agent.local.LocalModel
import app.glider.agent.settings.CheckerChoice
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.core.llm.JevJudge
import app.glider.core.llm.ProviderKind

fun hostOf(url: String): String = Uri.parse(url).host.orEmpty()

/** Plain descriptions of each provider. */
fun ProviderKind.label(): Pair<String, String> = when (this) {
    ProviderKind.ANTHROPIC -> "Anthropic" to "Claude models"
    ProviderKind.OPENAI -> "OpenAI" to "GPT models"
    ProviderKind.GEMINI -> "Google Gemini" to "Gemini models"
    ProviderKind.OPENROUTER -> "OpenRouter" to "Many models with one key"
    ProviderKind.OLLAMA -> "Your own server" to "Ollama or LM Studio on your network"
    ProviderKind.COMPATIBLE -> "Other compatible server" to "Any OpenAI-compatible API"
    ProviderKind.ON_DEVICE -> "On this phone (beta)" to "Gemma 4, offline, no key. Simple tasks only"
    ProviderKind.DEMO -> "Demo" to "An offline test, no key needed"
}

private fun CheckerChoice.label(): Pair<String, String> = when (this) {
    CheckerChoice.FAST_MODEL -> "Your provider’s fast model" to "Sees the screenshot. No extra key."
    CheckerChoice.JEV_OPENROUTER -> "Jev, through OpenRouter" to "About 0.2–0.5 s. Uses your OpenRouter key."
    CheckerChoice.JEV_TYPESAFE -> "Jev, through TypeSafe" to "About 0.2–0.5 s. Needs a TypeSafe key."
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onModel: () -> Unit,
    onChecker: () -> Unit,
    onShortcuts: () -> Unit,
    onPrivacy: () -> Unit,
    onAbout: () -> Unit,
    onOpen: (Route) -> Unit = {},
) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    val service by GliderAccessibilityService.instance.collectAsState()
    val history by GliderApp.history.tasks.collectAsState()
    var askMessages by remember { mutableStateOf(settings.askBeforeMessages) }
    var askCalls by remember { mutableStateOf(settings.askBeforeCalls) }
    val kind = settings.providerKind

    GliderScreen("Settings", onBack) {
        item { Column {
            SectionLabel("Assistant")
            Card {
                Column {
                    ListRow("Model", if (kind == ProviderKind.DEMO) "Demo, offline" else "${kind.label().first} · ${Names.model(settings.model(kind), kind)}", GliderIcons.Chip, onModel)
                    ListRow("Done check", settings.checker.label().first, GliderIcons.Bolt, onChecker)
                    ListRow(
                        "Voice and shortcuts",
                        settings.volumeShortcut.howToTalk()?.let { "To talk, ${it}" } ?: "Speak from the bubble or a shortcut",
                        GliderIcons.Mic, onShortcuts,
                    )
                    ListRow(
                        "Phrasebook",
                        settings.phrases.let { b ->
                            if (b.isEmpty()) "Teach Glider how someone speaks"
                            else "${b.count { it.kind == app.glider.core.phrases.Phrase.Kind.REQUEST }} requests · ${b.count { it.kind == app.glider.core.phrases.Phrase.Kind.WORD }} words"
                        },
                        GliderIcons.Message, { onOpen(Route.Phrasebook) },
                    )
                    ListRow(
                        "“Hey ${settings.wakeName}”",
                        if (settings.wakeWordOn) "On: listens for its name, on this phone only" else "Off: start Glider by saying its name",
                        GliderIcons.Speaker, { onOpen(Route.Wake) },
                    )
                    ListRow(
                        "Show on screen",
                        listOfNotNull("bubble".takeIf { settings.showBubble }, "accessibility button".takeIf { settings.showAccessibilityButton })
                            .joinToString(" and ").replaceFirstChar(Char::uppercase).ifEmpty { "Nothing: Glider stays out of sight" },
                        GliderIcons.Plane, { onOpen(Route.OnScreen) }, divider = false,
                    )
                }
            }
        } }
        item { Column {
            SectionLabel("What Glider may use")
            Card {
                Column {
                    ListRow(
                        "Apps Glider may use",
                        if (settings.appsLimited) "Only ${settings.allowedApps.size} app" + (if (settings.allowedApps.size == 1) "" else "s") else "All apps",
                        GliderIcons.App, { onOpen(Route.Apps) },
                    )
                    ListRow(
                        "People and calls",
                        "Calls: " + (if (settings.callVia == app.glider.core.commands.CallVia.PHONE) "phone" else "WhatsApp") + " · video: WhatsApp",
                        GliderIcons.Phone, { onOpen(Route.People) }, divider = false,
                    )
                }
            }
        } }
        item { Column {
            SectionLabel("Safety")
            Card {
                Column {
                    ListRow(
                        "Ask before messages and posts",
                        if (askMessages) "Glider asks before it sends" else "Sends when your task asks it to",
                        GliderIcons.Message,
                        trailing = { GliderSwitch(askMessages, { askMessages = it; settings.askBeforeMessages = it }, "Ask before messages and posts") },
                    )
                    ListRow(
                        "Ask before calls",
                        if (askCalls) "Glider asks before calls and video calls" else "Calls when your task asks it to",
                        GliderIcons.Phone,
                        trailing = { GliderSwitch(askCalls, { askCalls = it; settings.askBeforeCalls = it }, "Ask before calls") },
                    )
                    ListRow("Always asks first", "Passwords, accounts, permissions, installs, blocking", GliderIcons.Shield)
                    ListRow("Never does", "Payments and banking apps, deleting anything, adult content", GliderIcons.Lock, divider = false, trailing = {
                        Pill("Blocked", C.AccentTint, C.AccentText)
                    })
                }
            }
            Text(
                "With an ask turned off, Glider still asks when the message or call came from something on screen rather than from you.",
                style = MaterialTheme.typography.bodySmall, color = C.Muted,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        } }
        item { Column {
            SectionLabel("Privacy")
            Card {
                Column {
                    ListRow("What leaves your phone", "Screenshots and labels, only during a task", GliderIcons.Eye, onPrivacy)
                    ListRow("Recent tasks", "${history.size} saved on this phone", GliderIcons.Lines, onPrivacy, divider = false)
                }
            }
        } }
        item { Column {
            SectionLabel("Glider")
            Card {
                Column {
                    ListRow(
                        "Accessibility service", if (service != null) "Lets Glider see and tap" else "Off: Glider can’t see or tap",
                        GliderIcons.Person, { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        trailing = {
                            val on = service != null
                            Pill(if (on) "On" else "Off", if (on) C.SageTint else C.AmberTint, if (on) C.SageText else C.AmberText, dot = if (on) C.Sage else C.AmberText)
                        },
                    )
                    ListRow(
                        "Family lock",
                        if (settings.settingsLocked) "On: settings need a PIN" else "Lock these settings with a PIN",
                        GliderIcons.Lock, { onOpen(Route.FamilyLock) },
                    )
                    ListRow("About Glider", "Version ${BuildConfig.VERSION_NAME} · Open source · Self-test", GliderIcons.Info, onAbout, divider = false)
                }
            }
        } }
    }
}

/** A selectable card row with a radio button, title and description. */
@Composable
private fun Choice(title: String, note: String, selected: Boolean, onSelect: () -> Unit) {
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
private fun LockNote(text: String) {
    Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(GliderIcons.Lock, contentDescription = null, tint = C.Muted, modifier = Modifier.size(16.dp).padding(top = 2.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = C.Muted)
    }
}

/** The saved-key row: dots, "Saved" and Replace; or a key field. */
@Composable
private fun KeyField(label: String, saved: Boolean, key: String, onKey: (String) -> Unit) {
    var replacing by remember { mutableStateOf(false) }
    if (saved && !replacing) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = C.Body, modifier = Modifier.padding(start = 4.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(C.Card)
                    .border(1.dp, C.Border, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("••••••••••••", style = MaterialTheme.typography.bodyLarge, color = C.Ink, modifier = Modifier.weight(1f))
                Pill("Saved", C.SageTint, C.SageText)
                LinkButton("Replace", { replacing = true }, color = C.Ink)
            }
        }
    } else {
        GliderField(key, onKey, label, placeholder = "Paste your key", password = true)
    }
}

@Composable
fun ModelScreen(onBack: () -> Unit, onboarding: Boolean = false, onContinue: () -> Unit = onBack) {
    val settings = GliderApp.settings
    var kind by remember { mutableStateOf(settings.providerKind) }
    var model by remember { mutableStateOf(settings.model(kind)) }
    var baseUrl by remember { mutableStateOf(settings.baseUrl(kind)) }
    var key by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val host = hostOf(baseUrl.ifBlank { kind.defaultBaseUrl })

    fun pick(k: ProviderKind) {
        kind = k
        model = settings.model(k)
        baseUrl = settings.baseUrl(k)
        key = ""
        custom = false
        message = null
    }

    fun save(): Boolean {
        if (kind.needsKey && key.isBlank() && !settings.hasKey(kind)) {
            message = "Add your ${kind.label().first} API key to continue."
            return false
        }
        settings.providerKind = kind
        settings.setModel(kind, model)
        settings.setBaseUrl(kind, baseUrl)
        if (key.isNotBlank()) settings.setApiKey(kind, key)
        key = ""
        message = null
        return true
    }

    GliderScreen(if (onboarding) null else "Model and key", if (onboarding) null else onBack) {
        if (onboarding) {
            item { OnboardingProgress(2) }
            item { Text("Choose your AI model", style = MaterialTheme.typography.displaySmall, color = C.Ink) }
        }
        item {
            Text(
                "Glider uses your own account with an AI provider, which you pay directly, or a small model on this phone. Glider has no account or server of its own.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ProviderKind.entries.forEach { k -> val (t, n) = k.label(); Choice(t, n, k == kind) { pick(k) } }
                }
            }
        }
        if (kind == ProviderKind.DEMO) {
            item { Text("Demo runs a short scripted task with no model and no network, to check that Glider can see and act on this phone.", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
        } else if (kind == ProviderKind.ON_DEVICE) {
            item { OnDeviceSection(LocalModel.of(model)) { model = it.id } }
        } else {
            item {
                if (kind.suggestions.isEmpty() || custom) {
                    GliderField(model, { model = it }, "Model", placeholder = kind.defaultModel.ifBlank { "model name" })
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Model", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = C.Body, modifier = Modifier.padding(start = 4.dp))
                        Box {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(C.Card)
                                    .border(1.dp, C.Border, RoundedCornerShape(16.dp)).clickable(role = Role.DropdownList) { menu = true }
                                    .padding(start = 16.dp, end = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(Names.model(model, kind), style = MaterialTheme.typography.titleSmall, color = C.Ink)
                                if (model == kind.suggestions.first()) Pill("Fastest · recommended", C.SageTint, C.SageText)
                                Box(Modifier.weight(1f))
                                Icon(GliderIcons.ChevronDown, contentDescription = null, tint = C.Muted, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                kind.suggestions.forEachIndexed { i, s ->
                                    DropdownMenuItem(
                                        text = { Text(Names.model(s, kind) + if (i == 0) "  ·  fastest" else "", style = MaterialTheme.typography.bodyMedium) },
                                        onClick = { model = s; menu = false },
                                    )
                                }
                                DropdownMenuItem(text = { Text("Other model…", style = MaterialTheme.typography.bodyMedium) }, onClick = { custom = true; menu = false })
                            }
                        }
                    }
                }
            }
            if (kind == ProviderKind.OLLAMA || kind == ProviderKind.COMPATIBLE) {
                item { GliderField(baseUrl, { baseUrl = it }, "Server address", placeholder = kind.defaultBaseUrl) }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyField(if (kind.needsKey) "API key" else "API key (if your server needs one)", settings.hasKey(kind), key) { key = it }
                    LockNote("Encrypted on this phone. Sent only to ${host.ifBlank { "your server" }}.")
                }
            }
        }
        message?.let { m -> item { Text(m, style = MaterialTheme.typography.bodySmall, color = C.Danger) } }
        item {
            PrimaryButton(if (onboarding) "Continue" else "Save", onClick = { if (save()) onContinue() }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun CheckerScreen(onBack: () -> Unit) {
    val settings = GliderApp.settings
    var choice by remember { mutableStateOf(settings.checker) }
    var model by remember { mutableStateOf(settings.jevModel) }
    var key by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<String?>(null) }
    val endpoint = when (choice) {
        CheckerChoice.JEV_OPENROUTER -> JevJudge.Endpoint.OPENROUTER
        CheckerChoice.JEV_TYPESAFE -> JevJudge.Endpoint.TYPESAFE
        CheckerChoice.FAST_MODEL -> null
    }
    val host = endpoint?.let { hostOf(it.baseUrl) }.orEmpty()
    var consented by remember(host) { mutableStateOf(host.isNotEmpty() && settings.consented(host)) }

    GliderScreen("Done check", onBack) {
        item {
            Text(
                "After each step, a fast check looks at whether the task is already done, so Glider can stop without another full step.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CheckerChoice.entries.forEach { c ->
                        val (t, n) = c.label()
                        Choice(t, n, c == choice) { choice = c; settings.checker = c; saved = null }
                    }
                }
            }
        }
        if (endpoint != null) {
            item {
                Text(
                    "Jev, by TypeSafe, answers yes-or-no questions in about 0.2–0.5 s. It also looks at taps on buttons Glider doesn’t recognize, in any language, and can add an ask before them. It never removes one. It gets text only: your task, the steps so far and the names of on-screen controls, never screenshots.",
                    style = MaterialTheme.typography.bodySmall, color = C.Muted,
                )
            }
            item {
                if (choice == CheckerChoice.JEV_TYPESAFE) {
                    KeyField("TypeSafe key", settings.hasSecret("typesafe"), key) { key = it }
                } else {
                    KeyField("OpenRouter key", settings.hasKey(ProviderKind.OPENROUTER), key) { key = it }
                }
            }
            item { GliderField(model, { model = it }, "Jev model", placeholder = endpoint.defaultModel) }
            item {
                Card {
                    ListRow("Send on-screen text to $host", "Only while a task runs", GliderIcons.Globe, divider = false, trailing = {
                        GliderSwitch(consented, { consented = it; settings.setConsented(host, it) }, "Send on-screen text to $host")
                    })
                }
            }
            item {
                PrimaryButton("Save", onClick = {
                    settings.jevModel = model
                    if (key.isNotBlank()) {
                        if (choice == CheckerChoice.JEV_OPENROUTER) settings.setApiKey(ProviderKind.OPENROUTER, key) else settings.setSecret("typesafe", key)
                        key = ""
                    }
                    saved = "Saved."
                }, modifier = Modifier.fillMaxWidth())
            }
            saved?.let { m -> item { Text(m, style = MaterialTheme.typography.bodySmall, color = C.SageText) } }
        }
    }
}

/** One line of the "what leaves your phone" lists. */
@Composable
private fun PrivacyLine(icon: ImageVector, text: String, tint: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 10.dp)) {
        IconTile(icon, bg, tint, size = 34.dp)
        Text(text, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = C.Ink)
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, onboarding: Boolean = false, onDone: () -> Unit = onBack) {
    val settings = GliderApp.settings
    val kind = settings.providerKind
    val host = hostOf(settings.baseUrl(kind).ifBlank { kind.defaultBaseUrl })
    val history by GliderApp.history.tasks.collectAsState()
    var consented by remember { mutableStateOf(kind.offline || settings.consented(host)) }
    // Demo and the on-phone model send nothing, so there is nothing to agree to.
    val demo = kind.offline

    GliderScreen(if (onboarding) null else "What leaves your phone", if (onboarding) null else onBack) {
        if (onboarding) {
            item { OnboardingProgress(3) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("What leaves your phone", style = MaterialTheme.typography.displaySmall, color = C.Ink)
                    Text(
                        when {
                            kind == ProviderKind.ON_DEVICE -> "Your model runs on this phone, so nothing below is sent. If you switch to a cloud model, this is what it receives."
                            demo -> "Demo runs only on this phone. When you pick a real model, this is what it receives."
                            else -> "Glider needs your OK before it sends anything to the model you chose."
                        },
                        style = MaterialTheme.typography.bodyMedium, color = C.Body,
                    )
                }
            }
        }
        item {
            Card(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
                Column {
                    Text(
                        if (demo) "Sent to your model, only while a task runs" else "Sent to $host, only while a task runs",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold), color = C.Ink,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                    PrivacyLine(GliderIcons.Camera, "Screenshots of your screen", C.AccentText, C.AccentTint)
                    PrivacyLine(GliderIcons.Lines, "Names of buttons and fields", C.AccentText, C.AccentTint)
                    PrivacyLine(GliderIcons.Message, "Your task and the steps so far", C.AccentText, C.AccentTint)
                }
            }
        }
        item {
            Card(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
                Column {
                    Text("Never sent", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold), color = C.Ink, modifier = Modifier.padding(bottom = 12.dp))
                    PrivacyLine(GliderIcons.Lock, "What you type in password fields", C.Sage, C.SageTint)
                    PrivacyLine(GliderIcons.Pause, "Anything when no task is running", C.Sage, C.SageTint)
                    PrivacyLine(GliderIcons.Key, "Your API key, except to its provider", C.Sage, C.SageTint)
                }
            }
        }
        item {
            Text(
                "Apps that block screenshots, like most banking apps, look black to Glider. Recent tasks are kept only on this phone.",
                style = MaterialTheme.typography.bodySmall, color = C.Muted,
            )
        }
        if (onboarding) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(if (demo) "Start using Glider" else "I agree, start using Glider", onClick = {
                        if (!demo) settings.setConsented(host, true)
                        settings.onboarded = true
                        onDone()
                    }, modifier = Modifier.fillMaxWidth())
                    if (!demo) LinkButton("Not now", { settings.onboarded = true; onDone() }, modifier = Modifier.align(Alignment.CenterHorizontally), color = C.Body)
                }
            }
        } else {
            if (!demo) {
                item {
                    Card {
                        ListRow("Send my screen to $host", "Only while a task runs", GliderIcons.Globe, divider = false, trailing = {
                            GliderSwitch(consented, { consented = it; settings.setConsented(host, it) }, "Send my screen to $host")
                        })
                    }
                }
            }
            item {
                Card {
                    ListRow("Recent tasks", "${history.size} saved on this phone", GliderIcons.Lines, divider = false, trailing = {
                        if (history.isNotEmpty()) LinkButton("Clear", { GliderApp.history.clear() }, color = C.Danger)
                    })
                }
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onStarted: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    GliderScreen("About Glider", onBack) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GliderMark(56.dp)
                Column {
                    Text("Glider", style = MaterialTheme.typography.titleLarge, color = C.Ink)
                    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
            }
        }
        item {
            Text(
                "Open source under the Apache 2.0 license. The planner and safety design follow Freefall (MIT). Type: Plus Jakarta Sans, SIL Open Font License 1.1.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card(padding = PaddingValues(18.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Self-test", style = MaterialTheme.typography.titleMedium, color = C.Ink)
                    Text(
                        "Checks that Glider can see and act on this phone, offline and with no model: it opens Settings, taps the search box, types, goes back, asks you once (Continue opens the dialer; no call is made) and finishes.",
                        style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    )
                    PrimaryButton("Run self-test", onClick = {
                        val error = AgentController.startSelfTest()
                        message = error
                        if (error == null) onStarted()
                    }, modifier = Modifier.fillMaxWidth(), height = 50.dp)
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Danger) }
                }
            }
        }
    }
}

@Composable
fun OnboardingProgress(step: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..3).forEach { i ->
                Box(Modifier.weight(1f).heightIn(min = 5.dp, max = 5.dp).clip(CircleShape).background(if (i <= step) C.Accent else C.Border))
            }
        }
        Text("Step $step of 3", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = C.Muted)
    }
}
