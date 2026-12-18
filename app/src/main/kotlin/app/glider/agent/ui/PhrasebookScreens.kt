package app.glider.agent.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import app.glider.agent.GliderApp
import app.glider.agent.settings.PhraseJson
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons
import app.glider.agent.voice.SpeechInput
import app.glider.core.phrases.MarwariStarter
import app.glider.core.phrases.Phrase
import app.glider.core.phrases.Phrasebook

/** How a sentence would be understood, for the "Try a sentence" box and the editor's warnings. */
private fun understand(text: String, book: List<Phrase>): String {
    if (text.isBlank()) return ""
    Phrasebook.match(text, book)?.let { m ->
        return "Runs: ${m.phrase.means}\nFrom “${m.said}”, ${(m.score * 100).toInt()}% alike."
    }
    val words = Phrasebook.forPrompt(text, book, 300).take(4)
    return if (words.isEmpty()) {
        "Not a saved request. The AI reads it as it is."
    } else {
        "Not a saved request. The AI reads it with her words:\n" + words.joinToString("\n") { "• $it" }
    }
}

/** Speech input in the language the person speaks, the same recognizer Glider uses for tasks. */
@Composable
private fun rememberRecorder(onText: (String) -> Unit, onPartial: (String) -> Unit, onError: (String) -> Unit, onListening: (Boolean) -> Unit): SpeechInput {
    val context = LocalContext.current
    val speech = remember { SpeechInput(context, onPartial = onPartial, onFinal = onText, onError = onError, onListening = onListening) }
    DisposableEffect(Unit) { onDispose { speech.destroy() } }
    return speech
}

private fun canRecord(context: Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhrasebookScreen(onBack: () -> Unit, onEdit: (Int, Phrase.Kind, String?) -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    var book by remember { mutableStateOf(settings.phrases) }
    var query by remember { mutableStateOf("") }
    var trial by remember { mutableStateOf("") }
    var trialResult by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var showUnchecked by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var unknown by remember { mutableStateOf(settings.unknown) }
    var message by remember { mutableStateOf<String?>(null) }
    fun save(list: List<Phrase>) {
        book = list
        settings.phrases = list
    }
    val recorder = rememberRecorder(
        onText = { trial = it; trialResult = understand(it, book) },
        onPartial = { trial = it },
        onError = { message = it },
        onListening = { listening = it },
    )
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recorder.start() }

    val requests = book.withIndex().filter { it.value.kind == Phrase.Kind.REQUEST }
    val words = book.withIndex().filter { it.value.kind == Phrase.Kind.WORD }
    val unchecked = book.count { it.starter }
    fun visible(list: List<IndexedValue<Phrase>>) = list.filter { (_, p) ->
        (!showUnchecked || p.starter) &&
            (query.isBlank() || p.said.any { it.contains(query.trim(), ignoreCase = true) } || p.means.contains(query.trim(), ignoreCase = true))
    }

    GliderScreen("Phrasebook", onBack) {
        item {
            Text(
                "Teach Glider how she says things. Record her saying a request and write what she means: when she says it again, Glider does exactly that. Her words also help the AI understand everything else she says.",
                style = MaterialTheme.typography.bodyMedium, color = C.Body,
            )
        }
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Try a sentence")
            GliderField(trial, { trial = it; trialResult = understand(it, book) }, "Say or type what she would say", placeholder = "भजन सुणा दयो", singleLine = false, trailing = {
                Box(
                    Modifier.clip(CircleShape).background(if (listening) C.Accent else C.AccentTint).clickable(role = Role.Button) {
                        if (listening) recorder.stop() else if (canRecord(context)) recorder.start() else askMic.launch(Manifest.permission.RECORD_AUDIO)
                    }.padding(10.dp),
                ) { androidx.compose.material3.Icon(GliderIcons.Mic, "Say it", tint = if (listening) androidx.compose.ui.graphics.Color.White else C.AccentText) }
            })
            if (trialResult.isNotEmpty()) {
                Card(padding = PaddingValues(14.dp)) { Text(trialResult, style = MaterialTheme.typography.bodyMedium, color = C.Ink) }
            }
        } }
        if (unknown.isNotEmpty()) {
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionLabel("Sentences to teach (${unknown.size})") }
                    LinkButton("Clear all", { unknown = emptyList(); settings.unknown = emptyList() }, color = C.Danger)
                }
                Text(
                    "She said these, and they were not in the phrasebook. Teach the ones she says often, so Glider does exactly what she means next time.",
                    style = MaterialTheme.typography.bodySmall, color = C.Body,
                )
            } }
            items(unknown.take(12), key = { "u" + it.text }) { u ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Card)
                        .border(1.dp, C.CardBorder, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("“${u.text}”", style = MaterialTheme.typography.titleSmall, color = C.Ink)
                    Text(
                        (if (u.count > 1) "Said ${u.count} times · " else "") + "Glider: ${u.result}",
                        style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 2,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinkButton("Teach", { onEdit(-1, Phrase.Kind.REQUEST, u.text) })
                        LinkButton("Dismiss", {
                            unknown = unknown - u
                            settings.unknown = unknown
                        }, color = C.Body)
                    }
                }
            }
        }
        if (!settings.marwariStarterAdded || book.isEmpty()) {
            item {
                Card(padding = PaddingValues(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Marwari starter list", style = MaterialTheme.typography.titleMedium, color = C.Ink)
                        Text(
                            "${MarwariStarter.words.size} common Marwari words and ${MarwariStarter.requests.size} everyday requests (call, bhajans, news, volume, time…). Marwari differs from town to town: check each one with her, and fix or delete what she says differently.",
                            style = MaterialTheme.typography.bodySmall, color = C.Body,
                        )
                        PrimaryButton("Add the starter list", {
                            val have = book.map { it.kind to it.said.first() }.toSet()
                            save(book + MarwariStarter.all.filter { (it.kind to it.said.first()) !in have })
                            settings.marwariStarterAdded = true
                            message = "Added. Entries marked “Check” are from the starter list."
                        }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        if (unchecked > 0) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("$unchecked to check", C.AmberTint, C.AmberText)
                    LinkButton(if (showUnchecked) "Show all" else "Show only these", { showUnchecked = !showUnchecked })
                    LinkButton("Remove unchecked", { confirmRemove = true }, color = C.Danger)
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Add a request", { onEdit(-1, Phrase.Kind.REQUEST, null) }, leading = GliderIcons.Mic, height = 48.dp)
                SecondaryButton("Add a word", { onEdit(-1, Phrase.Kind.WORD, null) }, height = 48.dp)
            }
        }
        if (book.size > 8) item { GliderField(query, { query = it }, "Find", placeholder = "A word or a meaning") }

        val shownRequests = visible(requests)
        item { SectionLabel("Her requests (${requests.size})") }
        if (shownRequests.isEmpty()) item { Text("None yet. Add one, like “भजन सुणा दयो” → Play bhajans on YouTube.", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
        items(shownRequests, key = { "r${it.index}" }) { (i, p) -> PhraseRow(p) { onEdit(i, p.kind, null) } }

        val shownWords = visible(words)
        item { SectionLabel("Her words (${words.size})") }
        if (shownWords.isEmpty()) item { Text("None yet. Add one, like “कोनी” = नहीं.", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
        items(shownWords, key = { "w${it.index}" }) { (i, p) -> PhraseRow(p) { onEdit(i, p.kind, null) } }

        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Keep a copy")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Share as text", {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Glider phrasebook")
                        .putExtra(Intent.EXTRA_TEXT, PhraseJson.write(book))
                    context.startActivity(Intent.createChooser(send, "Save or send the phrasebook"))
                }, height = 48.dp, leading = GliderIcons.Share)
                SecondaryButton("Import", { importing = true }, height = 48.dp)
            }
            Text(
                "The phrasebook stays on this phone. Share it to keep a copy or set up another phone; the text holds only her phrases and meanings. While a task runs, the AI model you chose sees the entries that fit it.",
                style = MaterialTheme.typography.bodySmall, color = C.Muted,
            )
        } }
        message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Body) } }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove $unchecked unchecked entries?") },
            text = { Text("Starter entries you have not checked are deleted. The ones you saved stay. You can add the starter list again later.") },
            confirmButton = {
                TextButton(onClick = {
                    save(book.filterNot { it.starter })
                    settings.marwariStarterAdded = false
                    confirmRemove = false
                    message = "Removed the starter entries you had not checked."
                }) { Text("Remove", color = C.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Keep them", color = C.Body) } },
        )
    }

    if (importing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { importing = false },
            title = { Text("Import a phrasebook") },
            text = { GliderField(text, { text = it }, "Paste the shared text", singleLine = false) },
            confirmButton = {
                TextButton(onClick = {
                    val add = PhraseJson.read(text)
                    if (add.isEmpty()) {
                        message = "That text holds no phrasebook entries."
                    } else {
                        val have = book.map { Triple(it.kind, it.said.first(), it.means) }.toSet()
                        val fresh = add.filter { Triple(it.kind, it.said.first(), it.means) !in have }
                        save(book + fresh)
                        message = "Added ${fresh.size} entries."
                    }
                    importing = false
                }) { Text("Import", color = C.AccentText) }
            },
            dismissButton = { TextButton(onClick = { importing = false }) { Text("Cancel", color = C.Body) } },
        )
    }
}

@Composable
private fun PhraseRow(p: Phrase, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(18.dp)).background(C.Card)
            .border(1.dp, C.CardBorder, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.said.first() + if (p.said.size > 1) "  +${p.said.size - 1}" else "", style = MaterialTheme.typography.titleSmall, color = C.Ink)
            val means = if (p.kind == Phrase.Kind.WORD) "= ${p.means}" + (if (p.note.isNotBlank()) " (${p.note})" else "") else "→ ${p.means}"
            Text(means + if (p.uses > 0) " · used ${p.uses}×" else "", style = MaterialTheme.typography.bodySmall, color = C.Muted)
        }
        if (p.starter) Pill("Check", C.AmberTint, C.AmberText)
        Chevron()
    }
}

private val EXAMPLES = listOf(
    "Call beta", "Video call beta on WhatsApp", "Play bhajans on YouTube", "Play today's Hindi news on YouTube",
    "Turn the volume up", "Open WhatsApp", "Read the newest WhatsApp message aloud", "Say what time it is now",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhraseEditScreen(index: Int, kind: Phrase.Kind, prefill: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = GliderApp.settings
    val book = remember { settings.phrases }
    val original = book.getOrNull(index)
    val editingKind = original?.kind ?: kind
    var said by remember { mutableStateOf(original?.said ?: listOfNotNull(prefill?.trim()?.takeIf { it.isNotEmpty() })) }
    var typed by remember { mutableStateOf("") }
    var means by remember { mutableStateOf(original?.means ?: "") }
    var note by remember { mutableStateOf(original?.note ?: "") }
    var partial by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val others = remember { book.filterIndexed { i, _ -> i != index } }

    /** Warns when a way of saying it already runs a different request. */
    fun clash(s: String): String? =
        if (editingKind != Phrase.Kind.REQUEST) null
        else Phrasebook.match(s, others)?.takeIf { !it.phrase.means.equals(means.trim(), ignoreCase = true) }
            ?.let { "“$s” already sounds like “${it.said}” (${it.phrase.means}). Make them more different, or Glider may mix them up." }

    val recorder = rememberRecorder(
        onText = { text ->
            partial = ""
            if (text.isNotBlank() && text !in said) said = said + text
            message = clash(text) ?: "Heard “$text”. Record it once or twice more if she says it in other ways."
        },
        onPartial = { partial = it },
        onError = { message = it },
        onListening = { listening = it },
    )
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recorder.start() }

    GliderScreen(if (editingKind == Phrase.Kind.REQUEST) "Her request" else "Her word", onBack) {
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("How she says it")
            Text(
                if (editingKind == Phrase.Kind.REQUEST) "Tap Record and let her say it as she normally would. Glider keeps what the phone heard, not the sound. Record it a few times, the ways she really says it."
                else "Type the word as she says it, or record her saying it.",
                style = MaterialTheme.typography.bodySmall, color = C.Body,
            )
            said.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Card).border(1.dp, C.CardBorder, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s, style = MaterialTheme.typography.bodyLarge, color = C.Ink, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                    LinkButton("Remove", { said = said - s }, color = C.Danger)
                }
            }
            if (listening || partial.isNotEmpty()) {
                Text(if (partial.isEmpty()) "Listening… let her speak" else "“$partial”", style = MaterialTheme.typography.bodyMedium, color = C.AccentText)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(if (listening) "Stop" else "Record her", {
                    if (listening) recorder.stop() else if (canRecord(context)) recorder.start() else askMic.launch(Manifest.permission.RECORD_AUDIO)
                }, leading = GliderIcons.Mic, height = 48.dp)
            }
            GliderField(typed, { typed = it }, "Or type it", placeholder = if (editingKind == Phrase.Kind.REQUEST) "भजन सुणा दयो" else "कोनी", trailing = {
                if (typed.isNotBlank()) LinkButton("Add", {
                    val t = typed.trim()
                    if (t !in said) said = said + t
                    message = clash(t)
                    typed = ""
                })
            })
        } }
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(if (editingKind == Phrase.Kind.REQUEST) "What she means" else "What it means")
            GliderField(
                means, { means = it },
                if (editingKind == Phrase.Kind.REQUEST) "Glider will do this" else "In Hindi or English",
                placeholder = if (editingKind == Phrase.Kind.REQUEST) "Play bhajans on YouTube" else "नहीं",
                singleLine = editingKind == Phrase.Kind.WORD,
            )
            if (editingKind == Phrase.Kind.REQUEST) {
                Text("Write it the way you would ask Glider yourself, in any language. Names like “beta” work when they are in People and calls.", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EXAMPLES.forEach { ex ->
                        Box(
                            Modifier.height(36.dp).clip(CircleShape).background(C.Fill).clickable(role = Role.Button) { means = ex }.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(ex, style = MaterialTheme.typography.labelMedium, color = C.Ink) }
                    }
                }
            } else {
                GliderField(note, { note = it }, "A short note for the AI (optional)", placeholder = "no, not")
            }
        } }
        message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Body) } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", {
                    val entry = Phrase(said, means.trim(), editingKind, note.trim(), starter = false, uses = original?.uses ?: 0, lastUsed = original?.lastUsed ?: 0)
                    val list = settings.phrases.toMutableList()
                    // A new entry that means the same as one already there becomes another way of saying it.
                    val same = if (original == null) list.indexOfFirst { it.kind == entry.kind && it.means.trim().equals(entry.means, ignoreCase = true) } else -1
                    when {
                        original != null && index in list.indices -> list[index] = entry
                        same >= 0 -> list[same] = list[same].copy(said = (list[same].said + said.filter { it !in list[same].said }).takeLast(10), starter = false)
                        else -> list += entry
                    }
                    settings.phrases = list
                    // A taught sentence leaves the "to teach" list.
                    if (prefill != null) settings.unknown = settings.unknown.filterNot { it.text == prefill }
                    onBack()
                }, modifier = Modifier.fillMaxWidth(), enabled = said.isNotEmpty() && means.isNotBlank())
                if (original != null) {
                    SecondaryButton("Delete", { confirmDelete = true }, modifier = Modifier.fillMaxWidth())
                }
                if (original?.starter == true) {
                    Text("Saving marks this starter entry as checked.", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${said.firstOrNull() ?: ""}”?") },
            confirmButton = {
                TextButton(onClick = {
                    settings.phrases = settings.phrases.filterIndexed { i, _ -> i != index }
                    confirmDelete = false
                    onBack()
                }) { Text("Delete", color = C.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep", color = C.Body) } },
        )
    }
}
