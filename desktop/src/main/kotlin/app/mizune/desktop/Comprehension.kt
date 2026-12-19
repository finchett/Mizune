package app.mizune.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.LineWords
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.ui.RankedTurns
import app.mizune.ui.scoringRank
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ComprehensionScore(val percent: Int?)

/** A finished count, with no [words] when the video has nothing to score. */
private class Counted(val words: Comprehension?)

private val loaders = RankedTurns(2)
/** A media server is asked about one video at a time. */
private val serverLoader = RankedTurns(1)
private val reader = RankedTurns(1)
private const val BATCH = 12

/** Sample across the whole track. Queue each subsequent batch behind other visible videos. */
internal suspend fun indexTrack(
    lines: List<String>,
    estimate: (Comprehension) -> Unit,
    rank: (sample: Boolean) -> Long = { 0 },
    split: (String) -> LineWords,
): Comprehension {
    val context = currentCoroutineContext()
    // Reuse dictionary work across batches, keeping only lines that occur more than once.
    val copies = lines.groupingBy { it }.eachCount()
    val repeated = mutableMapOf<String, LineWords>()
    fun count(text: List<String>) = Comprehension.index(text) {
        context.ensureActive()
        if (copies[it] == 1) split(it) else repeated.getOrPut(it) { split(it) }
    }
    if (lines.size <= BATCH) return reader.take({ rank(true) }) { count(lines) }
    val sample = (0 until BATCH).map { ((it + 0.5) * lines.size / BATCH).toInt() }.toSet()
    val first = reader.take({ rank(true) }) { count(sample.map(lines::get)) }
    estimate(first)
    val counts = first.counts.toMutableMap()
    for (part in lines.filterIndexed { i, _ -> i !in sample }.chunked(BATCH)) {
        for ((word, n) in reader.take({ rank(false) }) { count(part) }.counts) counts[word] = (counts[word] ?: 0) + n
    }
    return Comprehension(counts)
}

/** Scores every video in a folder: those on screen first, then the rest so they are ready when scrolled to. */
@Composable
internal fun rememberFolderScores(
    app: DesktopApp, known: Set<String>?, videos: List<Video>, visible: (Video) -> Boolean = { true },
): Map<Video, ComprehensionScore> {
    val scores = remember { mutableStateMapOf<Video, ComprehensionScore>() }
    for ((order, video) in videos.withIndex()) key(video) {
        val score = rememberComprehension(app, known, video, order = order) { visible(video) }
        DisposableEffect(score) {
            if (score != null) scores[video] = score
            onDispose { scores.remove(video) }
        }
    }
    return scores
}

@Composable
internal fun rememberComprehension(
    app: DesktopApp,
    known: Set<String>?,
    video: Video,
    track: SubtitleTrack? = null,
    order: Int = 0,
    visible: () -> Boolean = { true },
): ComprehensionScore? {
    if (known == null || track?.pictures != null) return null
    // counting a server video's words needs its subtitles from the server
    val remote = (video as? ServerVideo)?.takeIf { track == null }
    if (remote != null && !app.serverLibrary.reachable(remote.account)) return null
    val setup by app.setupStatus.collectAsState()
    if (setup != null) return null
    val installs by app.catalogInstalls.collectAsState()
    val installed = installs.count { it.value == DesktopApp.CatalogInstall.Done }
    val target = app.settings.targetLanguage
    val peek = app.settings.peekLanguage
    val saved = if (track == null) app.settings.trackChoice(video.key, "primary") else null
    val index = remember(video.key, track, saved, target, peek, app.dictionaryChanges, installed) { mutableStateOf<Counted?>(null) }
    LaunchedEffect(index) {
        try {
            withContext(Dispatchers.IO) {
                val cache = app.comprehensionCache
                // its version and tracks, which the video itself isn't read for
                val playback = remote?.let {
                    serverLoader.take({ scoringRank(visible(), true, order) }) { app.serverPlayback(it) }
                }
                // The picker can still have the old track open after a sidecar changes.
                val sources = if (track == null) app.subtitleSources(video, playback) else track.cues.map { it.text }
                val selection = if (track == null) listOf("library", saved, target, peek)
                    else listOf("picker", track.name, track.language)
                val file = cache.entry(sources, selection, app.database.dictionaries())
                val cached = cache.read(file)
                if (cached != null) {
                    index.value = Counted(cached)
                    return@withContext
                }
                val selected = track ?: (if (remote == null) loaders else serverLoader).take({ scoringRank(visible(), true, order) }) {
                    val tracks = app.loadSubtitles(video, playback)
                    tracks.firstOrNull { it.name == saved } ?: SubtitleFiles.pickPrimary(tracks, target)
                }
                if (selected == null || !SubtitleFiles.isJapanese(selected)) {
                    index.value = Counted(null)
                    return@withContext
                }
                val full = indexTrack(
                    selected.cues.map { it.text }, { index.value = Counted(it) },
                    { scoringRank(visible(), it, order) },
                ) { lineWords(app, it) }
                index.value = Counted(full)
                cache.write(file, full)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A missing video or unreadable subtitle should never prevent browsing.
            index.value = Counted(null)
        }
    }
    val counted = index.value ?: return ComprehensionScore(null)
    return remember(counted, known) {
        counted.words?.percentage(known)?.let(::ComprehensionScore)
    }
}
