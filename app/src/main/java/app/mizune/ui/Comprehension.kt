package app.mizune.ui

import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.mizune.App
import app.mizune.anki.AnkiDroid
import app.mizune.dictionary.BundledDictionaries
import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.LineWords
import app.mizune.library.LibraryFile
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class AndroidScore(val percent: Int?)

/** A finished count, with no [words] when the video has nothing to score. */
private class Counted(val words: Comprehension?)

private val readers = RankedTurns(2)
private val dictionary = RankedTurns(1)
private val cacheWrites = Mutex()
private const val SAMPLE_SIZE = 12

@Composable
internal fun rememberComprehensionDeck(app: App): Set<String>? {
    val prefs = app.prefs
    if (!prefs.showComprehension || !prefs.ankiEnabled) return null
    val decks = prefs.checkedDecks ?: setOf(prefs.ankiDeck)
    if (decks.isEmpty()) return null
    val mature = prefs.matureOnly
    val key = JSONArray().put(JSONArray(decks.sorted())).put(mature).put(prefs.wordMappingKey).toString()
    var known by remember(key) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(key) {
        known = prefs.cachedComprehensionWords(key)
        withContext(Dispatchers.IO) {
            runCatching { AnkiDroid(app).deckWords(decks, mature, prefs::cardFormat).known }.getOrNull()
        }?.let {
            prefs.cacheComprehensionWords(key, it)
            known = it
        }
    }
    return known
}

/** Scores every video in a folder, on screen or not, so that only one of them is the closest. */
@Composable
internal fun rememberFolderScores(
    app: App, known: Set<String>?, videos: List<LibraryFile>, siblings: List<LibraryFile>,
    visible: (String) -> Boolean,
): Map<String, AndroidScore> {
    val scores = remember { mutableStateMapOf<String, AndroidScore>() }
    videos.forEachIndexed { order, video ->
        val id = video.uri.toString()
        key(id) {
            val score = rememberEpisodeScore(app, known, video, siblings, order = order) { visible(id) }
            DisposableEffect(score) {
                if (score != null) scores[id] = score
                onDispose { scores.remove(id) }
            }
        }
    }
    return scores
}

@Composable
internal fun rememberEpisodeScore(
    app: App,
    known: Set<String>?,
    video: LibraryFile,
    siblings: List<LibraryFile>,
    track: SubtitleTrack? = null,
    order: Int = 0,
    visible: () -> Boolean = { true },
): AndroidScore? {
    if (known == null || track?.pictures != null) return null
    val setup by BundledDictionaries.status.collectAsState()
    if (setup != null) return null
    val target = app.prefs.targetLanguage
    val peek = app.prefs.peekLanguage
    val saved = app.prefs.trackChoice(video.uri.toString(), "primary")
    val result = remember(video, siblings, track, target, peek, saved) {
        mutableStateOf<Counted?>(null)
    }
    LaunchedEffect(result) {
        try {
            withContext(Dispatchers.IO) {
                val sources = if (track == null) listOf(video) + siblings.filter {
                    SubtitleFiles.isSidecarFor(video.name, it.name)
                } else track.cues.map { it.text }
                val key = JSONArray().put(1).put(JSONArray(sources.map { it.toString() }))
                    .put(JSONArray(listOf(track?.name, track?.language, saved, target, peek)))
                    .put(JSONArray(app.dictionaryDatabase.dictionaries().map { it.toString() })).toString()
                val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
                val file = File(app.cacheDir, "comprehension/" + android.util.Base64.encodeToString(
                    digest, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
                ))
                val cache = AtomicFile(file)
                val cached = runCatching {
                    val words = JSONObject(cache.readFully().decodeToString())
                    Comprehension(words.keys().asSequence().associateWith { words.getInt(it).also { n -> require(n > 0) } })
                }.getOrNull()
                if (cached != null) {
                    result.value = Counted(cached)
                    return@withContext
                }
                val selected = track ?: readers.take({ scoringRank(visible(), true, order) }) {
                    val tracks = app.subtitleLoader.load(video, siblings, listOfNotNull(target, peek))
                    if (saved == "") null else tracks.firstOrNull { it.name == saved }
                        ?: SubtitleFiles.pickPrimary(tracks, target)
                }
                if (selected == null || !SubtitleFiles.isJapanese(selected)) {
                    result.value = Counted(null)
                    return@withContext
                }
                val full = analyseTrack(
                    app, selected.cues.map { it.text }, { scoringRank(visible(), it, order) },
                ) { result.value = Counted(it) }
                result.value = Counted(full)
                cacheWrites.withLock {
                    runCatching {
                        val output = cache.startWrite()
                        try {
                            output.write(JSONObject(full.counts).toString().encodeToByteArray())
                            cache.finishWrite(output)
                        } catch (error: Exception) {
                            cache.failWrite(output)
                            throw error
                        }
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            result.value = Counted(null)
        }
    }
    val counted = result.value ?: return AndroidScore(null)
    return remember(counted, known) {
        counted.words?.percentage(known)?.let(::AndroidScore)
    }
}

private suspend fun analyseTrack(
    app: App, lines: List<String>, rank: (sample: Boolean) -> Long, estimate: (Comprehension) -> Unit,
): Comprehension {
    val context = currentCoroutineContext()
    val memo = mutableMapOf<String, LineWords>()
    fun count(batch: List<String>) = Comprehension.index(batch) { line ->
        context.ensureActive()
        memo.getOrPut(line) { SubtitleLookup(app.lookup, line).split() }
    }
    if (lines.size <= SAMPLE_SIZE) return dictionary.take({ rank(true) }) { count(lines) }
    val sample = (0 until SAMPLE_SIZE).map { ((it + 0.5) * lines.size / SAMPLE_SIZE).toInt() }.toSet()
    val first = dictionary.take({ rank(true) }) { count(sample.map(lines::get)) }
    estimate(first)
    val counts = first.counts.toMutableMap()
    for (batch in lines.filterIndexed { i, _ -> i !in sample }.chunked(SAMPLE_SIZE)) {
        dictionary.take({ rank(false) }) { count(batch) }.counts.forEach { (word, count) -> counts[word] = (counts[word] ?: 0) + count }
    }
    return Comprehension(counts)
}

internal fun closestAndroidVideo(scores: Map<String, AndroidScore>, target: Int): String? =
    scores.filterValues { it.percent != null }.takeIf { it.size >= 2 }?.entries?.minWithOrNull(
        compareBy<Map.Entry<String, AndroidScore>> { abs(it.value.percent!! - target) }
            .thenByDescending { it.value.percent!! }.thenBy { it.key },
    )?.key
