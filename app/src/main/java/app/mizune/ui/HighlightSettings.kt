package app.mizune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mizune.App
import app.mizune.anki.AnkiDroid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HighlightSettings(app: App, ankiEnabled: Boolean, frequencySetup: @Composable () -> Unit) {
    val prefs = app.prefs
    var colours by remember { mutableStateOf(prefs.frequencyColours) }
    var palette by remember { mutableStateOf(prefs.frequencyPalette) }
    SettingRow(tr("Colour words by frequency"), tr("Automatic lookup favours more common words.")) {
        Switch(colours, { colours = it; prefs.frequencyColours = it })
    }
    frequencySetup()
    if (colours) {
        val scheme = MaterialTheme.colorScheme
        val dark = scheme.surface.luminance() < .5f
        listOf(tr("Very common"), tr("Common"), tr("Less common"), tr("Rare")).forEachIndexed { i, label ->
            val colour = palette.colour(i, dark, scheme.onSurface)
            var edit by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                FrequencyIcon(i, colour, Modifier.size(20.dp))
                Text(label, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                val limit = palette.thresholds.getOrNull(i)
                if (limit == null) {
                    Text(tr("Above {0}", palette.thresholds.last()), style = MaterialTheme.typography.labelLarge)
                } else {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ open = true }) { Text(tr("Up to {0}", limit)) }
                        DropdownMenu(open, { open = false }) {
                            FrequencyPalette.choices[i].forEach { rank ->
                                DropdownMenuItem({ Text(tr("Up to {0}", rank)) }, {
                                    palette = palette.copy(thresholds = palette.thresholds.toMutableList().apply { set(i, rank) })
                                    prefs.frequencyPalette = palette
                                    open = false
                                })
                            }
                        }
                    }
                }
                TextButton({ edit = true }, Modifier.size(48.dp).semantics { contentDescription = tr("{0} word colour", label) }, contentPadding = PaddingValues(0.dp)) {
                    Box(Modifier.size(22.dp).background(colour, CircleShape))
                }
            }
            if (edit) ColourDialog(label, colour, dark, { edit = false }) { rgb ->
                palette = palette.copy(overrides = palette.overrides.toMutableList().apply { set(i, rgb) })
                prefs.frequencyPalette = palette
                edit = false
            }
        }
    }
    if (!ankiEnabled) return
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    AnkiHighlightSettings(app)
}

@Composable
internal fun AnkiHighlightSettings(app: App, onboarding: Boolean = false) {
    val prefs = app.prefs
    var dim by remember { mutableStateOf(prefs.highlightWithAnki) }
    SettingRow(tr("Highlight words with Anki"), tr("Dim known words and favour new words in automatic lookup.")) {
        Switch(dim, { dim = it; prefs.highlightWithAnki = it })
    }
    var showScores by remember { mutableStateOf(prefs.showComprehension) }
    SettingRow(tr("Show known word percentage"), tr("Score Japanese text subtitles against your selected Anki decks.")) {
        Switch(showScores, { showScores = it; prefs.showComprehension = it })
    }
    if (showScores && !onboarding) {
        var target by remember { mutableIntStateOf(prefs.comprehensionTarget) }
        ChoiceRow(tr("Known word target"), "$target%", comprehensionTargets.map { "$it%" },
            tr("Badge colours show how each video compares with this target.")) {
            target = it.removeSuffix("%").toInt()
            prefs.comprehensionTarget = target
        }
    }
    if (dim || showScores) SettingSwitchRow(tr("Mature cards only"), tr("Count words with a review interval of at least 21 days."),
        prefs.matureOnly) { prefs.matureOnly = it }
    if (onboarding && !dim && !showScores) return
    var decks by remember { mutableStateOf(prefs.checkedDecks) }
    var choosing by remember { mutableStateOf(false) }
    SettingRow(tr("Decks to check"), decks?.joinToString() ?: tr("Follow the deck for new cards.")) {
        TextButton({ choosing = true }) { Text(tr("Choose")) }
    }
    if (choosing) DeckDialog(app, decks, { choosing = false }) {
        decks = it
        prefs.checkedDecks = it
        choosing = false
    }
}

@Composable
private fun ColourDialog(label: String, colour: Color, dark: Boolean, dismiss: () -> Unit, save: (Int?) -> Unit) {
    fun hex(rgb: Int) = (rgb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
    var value by remember { mutableStateOf(hex(colour.toArgb())) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(tr("{0} words", label)) }, text = {
        Column {
            Row {
                for (rgb in if (dark) FrequencyPalette.darkColours else FrequencyPalette.lightColours) {
                    IconButton({ value = hex(rgb) }) {
                        Box(Modifier.size(28.dp).semantics { contentDescription = hex(rgb) }.background(Color(rgb or 0xFF000000.toInt()), CircleShape))
                    }
                }
                TextButton({ save(null) }) { Text(tr("Default")) }
            }
            OutlinedTextField(value, { input ->
                val digits = input.removePrefix("#")
                if (digits.length <= 6 && digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) value = digits
            }, singleLine = true, label = { Text(tr("Hex colour")) }, prefix = { Text("#") })
        }
    }, confirmButton = {
        TextButton({ save(value.toInt(16)) }, enabled = value.length == 6) { Text(tr("Apply")) }
    }, dismissButton = { TextButton(dismiss) { Text(tr("Cancel")) } })
}

@Composable
private fun DeckDialog(app: App, decks: Set<String>?, dismiss: () -> Unit, save: (Set<String>?) -> Unit) {
    var choices by remember { mutableStateOf<List<String>?>(null) }
    var selection by remember { mutableStateOf(decks ?: setOf(app.prefs.ankiDeck)) }
    LaunchedEffect(app) {
        choices = withContext(Dispatchers.IO) { runCatching { AnkiDroid(app).decks() }.getOrDefault(emptyList()) }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(tr("Decks to check")) }, text = {
        Column {
            TextButton({ save(null) }) { Text(tr("Follow the deck for new cards")) }
            val names = choices
            if (!names.isNullOrEmpty()) {
                TextButton({ selection = names.toSet() }) { Text(tr("Select all decks")) }
            }
            when {
                names == null -> Text(tr("Reading decks…"))
                names.isEmpty() -> Text(AnkiDroid.unavailable(app)?.let { tr(it) } ?: tr("Check the AnkiDroid connection in Settings."))
                else -> LazyColumn {
                    items((names + selection).distinct(), key = { it }) { name ->
                        val checked = name in selection
                        Row(Modifier.fillMaxWidth().clickable {
                            selection = if (checked) selection - name else selection + name
                        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null)
                            Text(name, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton({ save(selection) }, enabled = selection.isNotEmpty() && !choices.isNullOrEmpty()) { Text(tr("Apply")) }
    }, dismissButton = { TextButton(dismiss) { Text(tr("Cancel")) } })
}
