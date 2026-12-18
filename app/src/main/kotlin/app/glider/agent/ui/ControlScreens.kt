package app.glider.agent.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.glider.agent.GliderApp
import app.glider.agent.access.Apps
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.people.AppChoice
import app.glider.agent.people.Calls
import app.glider.agent.people.Contacts
import app.glider.agent.run.AgentController
import app.glider.agent.settings.Nickname
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.core.commands.CallVia
import app.glider.core.commands.Contact
import app.glider.core.commands.MessageVia
import app.glider.core.input.VolumeShortcut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A radio row with a title and a note, used by the choice lists on these screens. */
@Composable
fun ChoiceRow(title: String, note: String?, selected: Boolean, onSelect: () -> Unit) {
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
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = C.Muted)
        }
    }
}

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = C.Muted) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(start = 4.dp, top = 8.dp))

// --- Show on screen ------------------------------------------------------------------------------

@Composable
fun OnScreenScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    var bubble by remember { mutableStateOf(settings.showBubble) }
    var button by remember { mutableStateOf(settings.showAccessibilityButton) }
    fun apply() = GliderAccessibilityService.instance.value?.applyOnScreen()

    GliderScreen("Show on screen", onBack) {
        item {
            Text(
                "Glider can show two ways to start it on every screen. Hide either or both; the other ways below keep working.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card {
                Column {
                    ListRow(
                        "Glider bubble", "The round button at the edge of the screen. Tap to type, hold to talk.", GliderIcons.Plane,
                        trailing = { GliderSwitch(bubble, { bubble = it; settings.showBubble = it; apply() }, "Glider bubble") },
                    )
                    ListRow(
                        "Accessibility button", "Android's own button (and its volume-key shortcut) for Glider.", GliderIcons.Person, divider = false,
                        trailing = { GliderSwitch(button, { button = it; settings.showAccessibilityButton = it; apply() }, "Accessibility button") },
                    )
                }
            }
            Note("If Android still shows its accessibility button, turn off “Glider shortcut” in Android’s Accessibility settings › Glider agent.")
        }
        item {
            val ways = buildList {
                add("Open the Glider app")
                settings.volumeShortcut.howToTalk()?.let { add(it.replaceFirstChar(Char::uppercase)) }
                if (isAssistant(context)) add("Your phone’s assistant gesture")
                if (settings.wakeWordOn) add("Say “${settings.wakeName}”")
                if (bubble) add("The bubble")
                if (button) add("The accessibility button")
            }
            Column {
                SectionLabel("Ways to start Glider now")
                Card(padding = PaddingValues(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ways.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = C.Body) }
                    }
                }
                if (!bubble && !button && settings.volumeShortcut == VolumeShortcut.OFF && !isAssistant(context)) {
                    Note("Only the Glider app is left. Turn on the Volume Up shortcut in Voice and shortcuts to start Glider from anywhere.", C.Danger)
                }
            }
        }
    }
}

// --- Apps Glider may use -------------------------------------------------------------------------

private class AppRow(val label: String, val pkg: String, val icon: ImageBitmap?)

@Composable
fun AppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    var limited by remember { mutableStateOf(settings.appsLimited) }
    var chosen by remember { mutableStateOf(settings.allowedApps) }
    var apps by remember { mutableStateOf<List<AppRow>?>(null) }
    var query by remember { mutableStateOf("") }
    val dialer = remember { AppChoice.dialer(context) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { loadApps(context) } }

    fun save(newLimited: Boolean = limited, newChosen: Set<String> = chosen) {
        limited = newLimited
        chosen = newChosen
        settings.appsLimited = newLimited
        settings.allowedApps = newChosen
    }

    GliderScreen("Apps Glider may use", onBack) {
        item {
            Text(
                "Keep Glider to the apps you choose. It will not open or touch any other app, and it tells you when a task needs one you have not allowed.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item {
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ChoiceRow("All apps", "Glider may use any app on the phone.", !limited) { save(newLimited = false) }
                    ChoiceRow("Only the apps I choose", "Tick them below.", limited) { save(newLimited = true) }
                }
            }
            if (limited && chosen.isEmpty()) Note("No app is ticked yet, so Glider can only go back and home.", C.Danger)
        }
        if (limited) {
            item {
                GliderField(query, { query = it }, "Find an app", placeholder = "YouTube, WhatsApp, Phone…")
            }
            val list = apps
            if (list == null) {
                item { Text("Loading your apps…", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
            } else {
                val shown = list.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
                    .sortedWith(compareByDescending<AppRow> { it.pkg in chosen }.thenBy { it.label.lowercase() })
                item {
                    Card {
                        Column {
                            shown.forEachIndexed { i, app ->
                                val on = app.pkg in chosen
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                        .toggleable(on, role = Role.Checkbox) { save(newChosen = if (it) chosen + app.pkg else chosen - app.pkg) }
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (app.icon != null) Image(app.icon, null, Modifier.size(34.dp)) else IconTile(GliderIcons.App)
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, style = MaterialTheme.typography.titleSmall, color = C.Ink)
                                        if (app.pkg == dialer) Text("Your phone app: also allows calls", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                                    }
                                    Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = C.Accent, uncheckedColor = C.Muted))
                                }
                                if (i < shown.lastIndex) Spacer(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(C.Divider))
                            }
                        }
                    }
                }
            }
            item { Note("Android’s permission pop-ups still appear over allowed apps, and Glider still asks before you allow anything.") }
        }
    }
}

private fun loadApps(context: Context): List<AppRow> {
    val pm = context.packageManager
    return Apps.all(context).map { app ->
        val icon = runCatching { pm.getApplicationIcon(app.packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        AppRow(app.label, app.packageName, icon)
    }
}

// --- People and calls ----------------------------------------------------------------------------

@Composable
fun PeopleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    var contactsOk by remember { mutableStateOf(Contacts.allowed(context)) }
    var callsOk by remember { mutableStateOf(Calls.canCallDirectly(context)) }
    var callVia by remember { mutableStateOf(settings.callVia) }
    var messageVia by remember { mutableStateOf(settings.messageVia) }
    var nicknames by remember { mutableStateOf(settings.nicknames) }
    var adding by remember { mutableStateOf(false) }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { contactsOk = it }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { callsOk = it }

    GliderScreen("People and calls", onBack) {
        item {
            Text(
                "Say “call Mummy” or “Papa ko video call karo”. Glider finds the person in your contacts, on this phone. When the name fits more than one person, it asks you which one.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item { Column {
            SectionLabel("Allow")
            Card {
                Column {
                    ListRow(
                        "Read contacts", if (contactsOk) "On. Only to find who you mean; no copy is kept." else "Needed to call or message people by name",
                        GliderIcons.Person, if (contactsOk) null else ({ askContacts.launch(Manifest.permission.READ_CONTACTS) }),
                        trailing = { PermissionPill(contactsOk) },
                    )
                    ListRow(
                        "Start phone calls", if (callsOk) "On. Calls start after your OK." else "Off: Glider opens the dialer and you press call",
                        GliderIcons.Phone, if (callsOk) null else ({ askCalls.launch(Manifest.permission.CALL_PHONE) }), divider = false,
                        trailing = { PermissionPill(callsOk) },
                    )
                }
            }
        } }
        item { Column {
            SectionLabel("Calls")
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ChoiceRow("Normal phone call", "Through your phone app. Recommended.", callVia == CallVia.PHONE) {
                        callVia = CallVia.PHONE; settings.callVia = CallVia.PHONE
                    }
                    ChoiceRow("WhatsApp call", "Free over the internet, if the person has WhatsApp.", callVia == CallVia.WHATSAPP) {
                        callVia = CallVia.WHATSAPP; settings.callVia = CallVia.WHATSAPP
                    }
                }
            }
            Note("Video calls always go through WhatsApp. Saying “on WhatsApp” or “normal call” in a task chooses for that call.")
        } }
        item { Column {
            SectionLabel("Messages")
            Card(padding = PaddingValues(6.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ChoiceRow("WhatsApp", null, messageVia == MessageVia.WHATSAPP) { messageVia = MessageVia.WHATSAPP; settings.messageVia = MessageVia.WHATSAPP }
                    ChoiceRow("Text message (SMS)", null, messageVia == MessageVia.SMS) { messageVia = MessageVia.SMS; settings.messageVia = MessageVia.SMS }
                    ChoiceRow("Let Glider choose", "WhatsApp, unless the task says otherwise.", messageVia == null) { messageVia = null; settings.messageVia = null }
                }
            }
            Note("Glider writes the message and asks before it sends, unless you turned that ask off.")
        } }
        item { Column {
            SectionLabel("Names you use")
            Card {
                Column {
                    nicknames.forEach { n ->
                        ListRow(
                            "“${n.nick}”", n.contactName, GliderIcons.Person,
                            trailing = {
                                LinkButton("Remove", {
                                    nicknames = nicknames - n
                                    settings.nicknames = nicknames
                                }, color = C.Danger)
                            },
                        )
                    }
                    ListRow(
                        "Add a name", "Like “beta” for Rahul Sharma, or “doctor sahab”", GliderIcons.Person,
                        if (contactsOk) ({ adding = true }) else ({ askContacts.launch(Manifest.permission.READ_CONTACTS) }), divider = false,
                    )
                }
            }
            Note("These people also get large Call and Video buttons on Glider’s home screen.")
        } }
    }

    if (adding) {
        AddNicknameDialog(onDismiss = { adding = false }) { nick, contact ->
            nicknames = nicknames.filterNot { it.nick.equals(nick, ignoreCase = true) } + Nickname(nick, contact.id, contact.name)
            settings.nicknames = nicknames
            adding = false
        }
    }
}

@Composable
private fun PermissionPill(on: Boolean) =
    Pill(if (on) "On" else "Allow", if (on) C.SageTint else C.AccentTint, if (on) C.SageText else C.AccentText)

@Composable
private fun AddNicknameDialog(onDismiss: () -> Unit, onSave: (String, Contact) -> Unit) {
    val context = LocalContext.current
    var nick by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Contact?>(null) }
    var all by remember { mutableStateOf<List<Contact>>(emptyList()) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { Contacts.all(context).orEmpty().sortedBy { it.name.lowercase() } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GliderField(nick, { nick = it }, "The name you say", placeholder = "beta, बेटा, doctor sahab")
                GliderField(query, { query = it; picked = null }, "Who is it?", placeholder = "Search your contacts")
                val matches = all.filter { query.isNotBlank() && it.name.contains(query.trim(), ignoreCase = true) }.take(6)
                matches.forEach { c ->
                    ChoiceRow(c.name, null, picked == c) { picked = c }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picked?.let { onSave(nick.trim(), it) } }, enabled = nick.isNotBlank() && picked != null) {
                Text("Save", color = if (nick.isNotBlank() && picked != null) C.AccentText else C.Hint)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = C.Body) } },
    )
}

/** Large Call and Video buttons for the people the user named, for the home screen. */
@Composable
fun FavouritePeople(onStarted: () -> Unit) {
    val settings = GliderApp.settings
    val people = settings.nicknames
    if (people.isEmpty()) return
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Your people")
        Card {
            Column {
                people.forEachIndexed { i, n ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(n.nick.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium, color = C.Ink)
                            Text(n.contactName, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                        }
                        SecondaryButton("Call", {
                            message = AgentController.start("call ${n.nick}")
                            if (message == null) onStarted()
                        }, height = 48.dp, leading = GliderIcons.Phone)
                        PrimaryButton("Video", {
                            message = AgentController.start("video call ${n.nick}")
                            if (message == null) onStarted()
                        }, height = 48.dp, leading = GliderIcons.Camera)
                    }
                    if (i < people.lastIndex) Spacer(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(C.Divider))
                }
            }
        }
        message?.let { Note(it, C.Danger) }
    }
}

// --- Family lock ---------------------------------------------------------------------------------

/** Settings stay open for a few minutes after the PIN, then lock again. */
object SettingsLock {
    private const val OPEN_MS = 5 * 60_000L
    @Volatile private var openUntil = 0L

    fun isOpen(): Boolean = !GliderApp.settings.settingsLocked || android.os.SystemClock.uptimeMillis() < openUntil
    fun open() { openUntil = android.os.SystemClock.uptimeMillis() + OPEN_MS }
    fun close() { openUntil = 0L }
}

/** Shows [content] once the PIN is right (or when no PIN is set). */
@Composable
fun PinGate(onBack: () -> Unit, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(SettingsLock.isOpen()) }
    if (open) {
        content()
        return
    }
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    GliderScreen("Settings are locked", onBack) {
        item {
            Text("Someone who looks after this phone locked Glider’s settings. Enter the PIN to change them.", style = MaterialTheme.typography.bodyMedium, color = C.Body)
        }
        item {
            GliderField(pin, { pin = it.filter(Char::isDigit).take(8); wrong = false }, "PIN", password = true)
            if (wrong) Note("That PIN is not right.", C.Danger)
        }
        item {
            PrimaryButton("Open settings", {
                if (GliderApp.settings.checkSettingsPin(pin)) {
                    SettingsLock.open()
                    open = true
                } else {
                    wrong = true
                    pin = ""
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = pin.length >= 4)
        }
    }
}

@Composable
fun FamilyLockScreen(onBack: () -> Unit) {
    val settings = GliderApp.settings
    var locked by remember { mutableStateOf(settings.settingsLocked) }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    GliderScreen("Family lock", onBack) {
        item {
            Text(
                "Set Glider up for someone, then lock its settings with a PIN, so the apps, people and safety choices stay as you left them. Tasks, talking and the home screen keep working.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        if (locked) {
            item {
                Card {
                    ListRow("Settings are locked", "Glider asks for the PIN before showing them", GliderIcons.Lock, divider = false, trailing = {
                        LinkButton("Remove lock", {
                            settings.setSettingsPin(null)
                            SettingsLock.close()
                            locked = false
                            message = "The lock is off."
                        }, color = C.Danger)
                    })
                }
            }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GliderField(pin, { pin = it.filter(Char::isDigit).take(8) }, "New PIN (4 to 8 digits)", password = true)
                    GliderField(again, { again = it.filter(Char::isDigit).take(8) }, "The same PIN again", password = true)
                    PrimaryButton("Lock settings", {
                        if (pin != again) {
                            message = "The two PINs are different."
                        } else {
                            settings.setSettingsPin(pin)
                            SettingsLock.open() // stays open for you for a few minutes
                            locked = true
                            pin = ""
                            again = ""
                            message = "Locked. Write the PIN down somewhere safe: removing Glider’s data is the only way to reset it."
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = pin.length >= 4 && again.length >= 4)
                }
            }
        }
        message?.let { item { Note(it, C.Body) } }
    }
}
