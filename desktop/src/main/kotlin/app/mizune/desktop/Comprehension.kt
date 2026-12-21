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
import androidx.compose.runtime.setValue
import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.LineWords
import app.mizune.servers.ServerCopy
import app.mizune.servers.playable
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
import java.io.File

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
            countVideo(app, video, track, order, visible) { index.value = it }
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

/**
 * Counts the words of [video], or of [track] of it, keeping the count for next time. [publish] is
 * given an estimate and then the full count. [counting] is called if it wasn't kept already.
 */
private suspend fun countVideo(
    app: DesktopApp,
    video: Video,
    track: SubtitleTrack?,
    order: Int,
    visible: () -> Boolean,
    counting: () -> Unit = {},
    publish: (Counted) -> Unit = {},
) = withContext(Dispatchers.IO) {
    val remote = (video as? ServerVideo)?.takeIf { track == null }
    val target = app.settings.targetLanguage
    val saved = if (track == null) app.settings.trackChoice(video.key, "primary") else null
    val cache = app.comprehensionCache
    // its version and tracks, which the video itself isn't read for
    val playback = remote?.let {
        serverLoader.take({ scoringRank(visible(), true, order) }) { app.serverPlayback(it) }
    }
    // The picker can still have the old track open after a sidecar changes.
    val sources = if (track == null) app.subtitleIdentities(video, playback) else track.cues.map { it.text }
    val selection = if (track == null) listOf("library", saved, target, app.settings.peekLanguage)
        else listOf("picker", track.name, track.language)
    val file = cache.entry(sources, selection, app.database.dictionaries())
    val cached = cache.read(file)
    if (cached != null) {
        publish(Counted(cached))
        return@withContext
    }
    counting()
    val selected = track ?: (if (remote == null) loaders else serverLoader).take({ scoringRank(visible(), true, order) }) {
        val tracks = app.loadSubtitles(video, playback)
        tracks.firstOrNull { it.name == saved } ?: SubtitleFiles.pickPrimary(tracks, target)
    }
    if (selected == null || !SubtitleFiles.isJapanese(selected)) {
        publish(Counted(null))
        return@withContext
    }
    val full = indexTrack(
        selected.cues.map { it.text }, { publish(Counted(it)) },
        { scoringRank(visible(), it, order) },
    ) { lineWords(app, it) }
    publish(Counted(full))
    cache.write(file, full)
}

/**
 * Counts the words of the whole library while it's open, so a card's figure is ready by the time
 * it's looked at. It waits its turn behind the cards on screen. [busy] while there's work to do.
 */
internal class BackgroundScoring(private val app: DesktopApp) {
    var busy by mutableStateOf(false)
        private set

    /** How much of the library has been looked at in this run, from 0 to 1. */
    var progress by mutableStateOf(0f)
        private set

    /** What has been looked at since the app started, so it isn't looked at again. */
    private val done = HashSet<String>()

    /** Goes through every video in the media folder and on the servers. Cancel to stop. */
    suspend fun run(dictionaries: Any) {
        try {
            progress = 0f
            // listed before any is counted, so that progress is out of the whole library
            val videos = videos()
            videos.forEachIndexed { i, video ->
                count(video, dictionaries)
                progress = (i + 1f) / videos.size
            }
        } finally {
            busy = false
        }
    }

    private suspend fun videos(): List<Video> {
        val videos = mutableListOf<Video>()
        withContext(Dispatchers.IO) {
            app.settings.libraryRoot?.let(::File)?.takeIf { it.isDirectory }
                ?.let { root -> videosUnder(root, depth = 4).forEach { videos += LocalVideo(it) } }
        }
        for (account in app.serverLibrary.accounts) {
            withContext(Dispatchers.IO) {
                if (app.serverLibrary.home(account) == null) app.serverLibrary.loadHome(account)
            }
            for (item in app.serverLibrary.home(account)?.items.orEmpty()) {
                visit(ServerCopy(account, item), videos, depth = 4)
            }
        }
        return videos
    }

    private suspend fun visit(copy: ServerCopy, videos: MutableList<Video>, depth: Int) {
        currentCoroutineContext().ensureActive()
        if (!app.serverLibrary.reachable(copy.account)) return
        if (copy.item.playable) {
            videos += ServerVideo(copy.account, copy.item)
            return
        }
        if (depth == 0) return
        val children = withContext(Dispatchers.IO) {
            if (app.serverLibrary.children(copy) == null) app.serverLibrary.loadChildren(copy)
            app.serverLibrary.children(copy)
        }
        for (child in children.orEmpty()) visit(ServerCopy(copy.account, child), videos, depth - 1)
    }

    private suspend fun count(video: Video, dictionaries: Any) {
        currentCoroutineContext().ensureActive()
        val settings = app.settings
        val look = listOf(
            video.key, settings.targetLanguage, settings.peekLanguage,
            settings.trackChoice(video.key, "primary"), dictionaries,
        ).joinToString("|")
        if (look in done) return
        try {
            // behind every card, on screen or off it
            countVideo(app, video, null, Int.MAX_VALUE, { false }, counting = { busy = true })
            done += look
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.logError("background word count", e)
        }
    }
}

/** Runs [BackgroundScoring] while this is shown, starting again when what it counts may have changed. */
@Composable
internal fun ScoreInBackground(app: DesktopApp, known: Set<String>?) {
    val setup by app.setupStatus.collectAsState()
    val installs by app.catalogInstalls.collectAsState()
    if (known == null || setup != null) return
    val dictionaries = app.dictionaryChanges to installs.count { it.value == DesktopApp.CatalogInstall.Done }
    LaunchedEffect(
        dictionaries, app.settings.libraryRoot, app.settings.targetLanguage,
        app.serverLibrary.accounts.filter { app.serverLibrary.reachable(it) }.map { it.id },
    ) {
        app.backgroundScoring.run(dictionaries)
    }
}
