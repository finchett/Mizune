package app.mizune.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mizune.App
import app.mizune.anki.AnkiDroid
import app.mizune.anki.CardFormat
import app.mizune.anki.CardFormats
import app.mizune.anki.CardSource
import app.mizune.anki.MizuneNoteType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What AnkiDroid reported: the collection's note types and decks. */
internal class AnkiCollection(val noteTypes: List<String>, val decks: List<String>)

/** The Anki section of the settings: cards go to AnkiDroid on the phone. */
@Composable
fun AnkiSettings(app: App) {
    val context = LocalContext.current
    val prefs = app.prefs
    val enabled = prefs.ankiEnabled
    val warning = LocalAnkiWarning.current
    var refresh by remember { mutableIntStateOf(0) }
    fun retry() {
        refresh++
        warning?.retry()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { retry() }

    SettingRow(
        tr("Make Anki cards"),
        tr("Tap Save or + to make a card with the line, audio and a screenshot. Cards go straight into AnkiDroid on this phone, even when AnkiDroid is closed."),
    ) {
        Switch(checked = enabled, onCheckedChange = {
            prefs.ankiEnabled = it
            if (it && AnkiDroid.installed(context) && !AnkiDroid.permitted(context)) permission.launch(AnkiDroid.PERMISSION)
        })
    }
    if (!enabled) return

    var collection by remember { mutableStateOf<Result<AnkiCollection>?>(null) }
    var noteType by remember { mutableStateOf(prefs.ankiNoteType) }
    var deck by remember { mutableStateOf(prefs.ankiDeck) }
    LaunchedEffect(refresh, warning?.problem) {
        collection = withContext(Dispatchers.IO) {
            runCatching {
                val anki = AnkiDroid(context)
                // Mizune's own note type and deck, when they're the ones chosen and AnkiDroid hasn't got them
                runCatching { MizuneNoteType.ensure(anki, noteType, deck, tr("Show translation")) }
                AnkiCollection(anki.noteTypes(), anki.decks())
            }
        }
    }

    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    val connected = collection?.getOrNull()
    if (connected == null) {
        val problem = AnkiDroid.unavailable(context)?.let { tr(it) }
        SettingRow(
            "AnkiDroid",
            // installed and allowed, AnkiDroid answers other apps only with its API on, and only once it has a collection
            problem ?: if (collection == null) tr("Connecting…")
            else tr("Couldn't reach AnkiDroid. In AnkiDroid, turn on Settings › Advanced › Enable AnkiDroid API, then retry. If it's new, open it once first."),
        ) {
            when {
                !AnkiDroid.installed(context) -> TextButton(onClick = { context.getAnkiDroid() }) { Text(tr("Get AnkiDroid ↗")) }
                !AnkiDroid.permitted(context) -> OutlinedButton(onClick = { permission.launch(AnkiDroid.PERMISSION) }) { Text(tr("Allow")) }
                else -> TextButton(onClick = ::retry) { Text(tr("Retry")) }
            }
        }
        return
    }

    // Mizune's own are offered before they're in AnkiDroid; choosing one makes it there
    ChoiceRow(tr("Note type"), noteType, (connected.noteTypes + MizuneNoteType.NAME).distinct()) {
        noteType = it
        prefs.ankiNoteType = it
        if (it !in connected.noteTypes) refresh++
    }
    Text(
        tr("Mizune makes its own deck and note type in AnkiDroid for cards, unless you choose others."),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
    )
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    ChoiceRow(tr("Deck"), deck, (connected.decks + MizuneNoteType.DECK).distinct()) {
        deck = it
        prefs.ankiDeck = it
        if (it !in connected.decks) refresh++
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    var tags by remember { mutableStateOf(prefs.ankiTags) }
    SettingRow(tr("Tags"), tr("Separated by spaces.")) {
        OutlinedTextField(
            value = tags,
            onValueChange = { tags = it; prefs.ankiTags = it },
            singleLine = true,
            modifier = Modifier.widthIn(max = 200.dp),
        )
    }

    // the chosen note type's fields, in AnkiDroid's order, with a source for every one of them
    var format by remember { mutableStateOf<CardFormat?>(null) }
    var fields by remember { mutableStateOf<List<String>>(emptyList()) }
    // once AnkiDroid's answered, so Mizune's own note type has been made if it's the one chosen
    LaunchedEffect(noteType, connected) {
        if (connected == null) return@LaunchedEffect
        val name = noteType
        val names = withContext(Dispatchers.IO) { runCatching { AnkiDroid(context).fieldNames(name) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        format = prefs.fillCardFormat(name, names)
        fields = names
    }
    val shownFormat = format?.takeIf { it.noteType == noteType }
    if (shownFormat != null) {
        fields.forEach { field ->
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            val source = shownFormat.fields[field] ?: CardSource.None
            ChoiceRow(field, tr(source.label), CardSource.entries.map { tr(it.label) }) { label ->
                val chosen = CardSource.entries.first { tr(it.label) == label }
                val updated = shownFormat.copy(fields = shownFormat.fields + (field to chosen))
                prefs.saveCardFormat(updated)
                format = updated
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        TextButton(
            onClick = { CardFormats.forNoteType(shownFormat.noteType, fields).also(prefs::saveCardFormat).also { format = it } },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(tr("Reset the fields")) }
    }

    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    val paddings = listOf(0f, 0.15f, 0.3f, 0.5f, 0.75f)
    var padding by remember { mutableStateOf(prefs.ankiAudioPadding) }
    ChoiceRow(tr("Audio around the line"), seconds(padding), paddings.map(::seconds), tr("So the first and last sounds aren't cut.")) { label ->
        padding = paddings.first { seconds(it) == label }
        prefs.ankiAudioPadding = padding
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    var animated by remember { mutableStateOf(prefs.ankiImageAnimated) }
    val kinds = listOf(tr("Animated"), tr("Still"))
    ChoiceRow(
        tr("Screenshot"), kinds[if (animated) 0 else 1], kinds,
        if (animated) tr("The whole line, moving, like a GIF.") else tr("The frame on screen when you add the card."),
    ) { animated = it == kinds[0]; prefs.ankiImageAnimated = animated }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    val heights = listOf(240, 360, 480, 720)
    var height by remember { mutableIntStateOf(prefs.ankiImageHeight) }
    ChoiceRow(
        tr("Screenshot height"), "$height px", heights.map { "$it px" },
        if (animated) tr("AVIF: roughly 25 KB a second at 360 px.") else "WebP.",
    ) { label ->
        height = heights.first { "$it px" == label }
        prefs.ankiImageHeight = height
    }
}

private fun seconds(value: Float) = value.toString().removeSuffix(".0") + " s"

/** A setting chosen from a menu: the current value on a button that opens it. */
@Composable
internal fun ChoiceRow(
    title: String,
    current: String?,
    options: List<String>,
    description: String? = null,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, description) {
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.widthIn(max = 220.dp)) {
                Text(
                    (current ?: tr("Choose…")) + "  ▾",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (current == null || current == tr(CardSource.None.label)) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { onSelect(option); open = false })
                }
            }
        }
    }
}
