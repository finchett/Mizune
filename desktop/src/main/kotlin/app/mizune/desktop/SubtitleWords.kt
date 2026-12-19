package app.mizune.desktop

import app.mizune.ui.FrequencyPalette
import app.mizune.ui.spans
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.mizune.ui.SubtitleSpan
import app.mizune.anki.AnkiConnect
import app.mizune.anki.AnkiException
import app.mizune.anki.AnkiUnreachable
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.TermEntry
import app.mizune.ui.AnkiCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

/** Membership includes young cards even when only mature words are dimmed. */
internal class DeckWords(
    val all: Set<String>,
    val highlighted: Set<String>?,
    val known: Set<String> = highlighted ?: all,
    val namesFor: (String) -> List<String>,
)

@Composable
internal fun rememberDeckWords(app: DesktopApp, session: PlayerSession?): DeckWords? {
    val settings = app.settings
    val highlight = settings.highlightWithAnki
    val score = settings.showComprehension
    if (!settings.ankiEnabled || (!highlight && !settings.simpleLookup && !score)) return null
    val decks = settings.decksToCheck.takeIf { it.isNotEmpty() } ?: return null
    val url = settings.ankiUrl
    val matureOnly = (highlight || score) && settings.matureOnly
    val mapping = settings.wordMappingKey
    val currentSession by rememberUpdatedState(session)
    var known by remember(url, decks, mapping, highlight, matureOnly, score) { mutableStateOf<DeckWords?>(null) }
    LaunchedEffect(url, decks, mapping, highlight, matureOnly, score, settings.deckRefresh) {
        val cache = if (score) DeckWordCache(app.dataDir, url, decks, mapping, matureOnly) else null
        if (known == null && cache != null) known = withContext(Dispatchers.IO) { cache.read(highlight) }
        val anki = AnkiConnect(url)
        var notes = emptyMap<Long, String>()
        fun snapshot(words: Map<Long, String>, mature: Map<Long, String>?): DeckWords {
            val all = words.values.filter { it.isNotBlank() }.toSet()
            val eligible = when {
                mature == null || mature === words -> all
                else -> mature.values.filter { it.isNotBlank() }.toSet()
            }
            // Resolve only the hovered word. getDecks reads each card individually in Anki.
            return DeckWords(all, eligible.takeIf { highlight }, eligible) { word ->
                anki.decksForNotes(words.filterValues { it == word }.keys.toList(), decks)
            }
        }
        val opened = snapshotFlow { currentSession }.drop(1).filterNotNull().map { Unit }
        val saved = app.anki.status.filterIsInstance<AnkiCards.Status.Done>().map { Unit }
        merge(opened, saved).onStart { emit(Unit) }.conflate().collect {
            // Never clear a working snapshot while refreshing or waiting for Anki to start.
            var retryDelay = 1_000L
            while (true) {
                try {
                    // On first load, dim mature words before downloading the younger cards.
                    val early = if (matureOnly && known == null) withContext(Dispatchers.IO) {
                        anki.deckWords(decks, notes, true, settings::wordField)
                    } else null
                    if (early != null) {
                        notes = early
                        known = withContext(Dispatchers.IO) {
                            snapshot(early, early).takeIf { !score || it.known.isNotEmpty() }
                        }
                    }
                    known = withContext(Dispatchers.IO) {
                        notes = anki.deckWords(decks, notes, wordField = settings::wordField)
                        val mature = early ?: if (matureOnly) anki.deckWords(decks, notes, true, settings::wordField) else null
                        if (notes.isNotEmpty() && notes.values.all { it.isBlank() }) null else {
                            snapshot(notes, mature).also { cache?.write(it) }
                        }
                    }
                    break
                } catch (e: AnkiException) {
                    delay(retryDelay)
                    if (e !is AnkiUnreachable) retryDelay = (retryDelay * 2).coerceAtMost(30_000L)
                }
            }
        }
    }
    return known
}

internal class SubtitleWords(
    val lines: Map<String, LineWords>,
    val deck: Set<String>?,
    val palette: FrequencyPalette,
    val colours: Boolean,
    val membership: Set<String>? = deck,
    val deckNames: ((String) -> List<String>)? = null,
    val keep: (LineWords) -> Unit,
) {
    // Translation can choose a different headword for the same span (いけない and いける).
    // Keep the actual matched expression for the tooltip. A partial selection is independent.
    fun deckMatch(line: LineWords?, start: Int, entry: TermEntry): String? {
        val checked = membership ?: return null
        if (entry.expression in checked) return entry.expression
        return line?.words?.firstOrNull {
            it.start == start && it.end == start + entry.sourceLength && it.expression in checked
        }?.expression
    }

    fun dimmedWord(text: String, index: Int): LineWords.Word? {
        val known = deck ?: return null
        return lines[text]?.words?.firstOrNull {
            it.study && index in it.start until it.end && it.expression in known
        }
    }
}

internal val LocalSubtitleWords = compositionLocalOf<SubtitleWords?> { null }

@Composable
internal fun subtitleStyles(text: String, overVideo: Boolean = false, alpha: Float = 1f): List<SubtitleSpan> {
    val style = LocalSubtitleWords.current ?: return emptyList()
    val line = style.lines[text] ?: return emptyList()
    val scheme = MaterialTheme.colorScheme
    val dark = overVideo || scheme.surface.luminance() < 0.5f
    val plain = if (overVideo) Color.White else scheme.onSurface
    return remember(line, style, dark, plain, alpha) {
        line.spans(style.palette, style.colours, style.deck, dark, plain, alpha)
    }
}
