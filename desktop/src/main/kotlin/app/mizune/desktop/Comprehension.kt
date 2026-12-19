package app.mizune.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.LineWords
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class ComprehensionScore(val percent: Int, val estimated: Boolean)
private data class Index(val words: Comprehension, val estimated: Boolean)

private val loaders = Semaphore(2)
private val reader = Mutex()
private const val BATCH = 12

/** Sample across the whole track. Queue each subsequent batch behind other visible videos. */
internal suspend fun indexTrack(
    lines: List<String>,
    estimate: (Comprehension) -> Unit,
    split: (String) -> LineWords,
): Comprehension {
    val context = currentCoroutineContext()
    // Reuse dictionary work across batches, keeping only lines that occur more than once.
    val copies = lines.groupingBy { it }.eachCount()
    val repeated = mutableMapOf<String, LineWords>()
    suspend fun batch(text: List<String>) = reader.withLock {
        Comprehension.index(text) {
            context.ensureActive()
            if (copies[it] == 1) split(it) else repeated.getOrPut(it) { split(it) }
        }
    }
    if (lines.size <= BATCH) return batch(lines)
    val sample = (0 until BATCH).map { ((it + 0.5) * lines.size / BATCH).toInt() }.toSet()
    val first = batch(sample.map(lines::get))
    estimate(first)
    val counts = first.counts.toMutableMap()
    for (part in lines.filterIndexed { i, _ -> i !in sample }.chunked(BATCH)) {
        for ((word, n) in batch(part).counts) counts[word] = (counts[word] ?: 0) + n
    }
    return Comprehension(counts)
}

@Composable
internal fun rememberComprehension(
    app: DesktopApp,
    known: Set<String>?,
    video: File,
    track: SubtitleTrack? = null,
): ComprehensionScore? {
    if (known == null || track?.pictures != null) return null
    val setup by app.setupStatus.collectAsState()
    if (setup != null) return null
    val installs by app.catalogInstalls.collectAsState()
    val installed = installs.count { it.value == DesktopApp.CatalogInstall.Done }
    val target = app.settings.targetLanguage
    val peek = app.settings.peekLanguage
    val saved = if (track == null) app.settings.trackChoice(video.absolutePath, "primary") else null
    val index = remember(video, track, saved, target, peek, app.dictionaryChanges, installed) { mutableStateOf<Index?>(null) }
    LaunchedEffect(index) {
        try {
            withContext(Dispatchers.IO) {
                val cache = app.comprehensionCache
                // The picker can still have the old track open after a sidecar changes.
                val sources = if (track == null) app.subtitleSources(video) else track.cues.map { it.text }
                val selection = if (track == null) listOf("library", saved, target, peek)
                    else listOf("picker", track.name, track.language)
                val file = cache.entry(sources, selection, app.database.dictionaries())
                val cached = cache.read(file)
                if (cached != null) {
                    index.value = Index(cached, false)
                    return@withContext
                }
                val selected = track ?: loaders.withPermit {
                    val tracks = app.loadSubtitles(video)
                    tracks.firstOrNull { it.name == saved } ?: SubtitleFiles.pickPrimary(tracks, target)
                }
                if (selected == null || !SubtitleFiles.isJapanese(selected)) return@withContext
                val full = indexTrack(selected.cues.map { it.text }, { index.value = Index(it, true) }) {
                    lineWords(app, it)
                }
                index.value = Index(full, false)
                cache.write(file, full)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A missing video or unreadable subtitle should never prevent browsing.
            index.value = null
        }
    }
    val counts = index.value ?: return null
    return remember(counts, known) {
        counts.words.percentage(known)?.let { ComprehensionScore(it, counts.estimated) }
    }
}
