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
import app.mizune.servers.ServerCopy
import app.mizune.servers.playable
import app.mizune.dictionary.CatalogDictionaries
import androidx.lifecycle.repeatOnLifecycle
import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.LineWords
import app.mizune.library.LibraryFile
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import java.io.File
import java.security.MessageDigest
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

/** Scores every video in a folder: those on screen first, then the rest so they are ready when scrolled to. */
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
    /** For a video on a media server, whose [video] then only has its key as its address. */
    server: ServerCopy? = null,
    visible: () -> Boolean = { true },
): AndroidScore? {
    if (known == null || track?.pictures != null) return null
    val setup by BundledDictionaries.status.collectAsState()
    if (setup != null) return null
    val target = app.prefs.targetLanguage
    val peek = app.prefs.peekLanguage
    val saved = app.prefs.trackChoice(video.uri.toString(), "primary")
    val result = remember(video, siblings, track, target, peek, saved, server) {
        mutableStateOf<Counted?>(null)
    }
    LaunchedEffect(result) {
        try {
            countVideo(app, video, siblings, track, server, order, visible) { result.value = it }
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

/**
 * Counts the words of [video], or of [track] of it, keeping the count for next time. [publish] is
 * given an estimate and then the full count. [counting] is called if it wasn't kept already.
 */
private suspend fun countVideo(
    app: App,
    video: LibraryFile,
    siblings: List<LibraryFile>,
    track: SubtitleTrack?,
    server: ServerCopy?,
    order: Int,
    visible: () -> Boolean,
    counting: () -> Unit = {},
    publish: (Counted) -> Unit,
) = withContext(Dispatchers.IO) {
    val target = app.prefs.targetLanguage
    val peek = app.prefs.peekLanguage
    val saved = app.prefs.trackChoice(video.uri.toString(), "primary")
        // a media server's video is asked how to play it, which says what its subtitles are read from
    val remote = server?.takeIf { track == null }?.let { copy ->
        val connected = app.servers.server(copy.account)
        connected?.let { it to readers.take({ scoringRank(visible(), true, order) }) { it.playback(copy.item.id) } }
    }
    if (server != null && track == null && remote == null) {
        publish(Counted(null))
        return@withContext
    }
    // the files chosen for it are read with its own
    val chosen = if (track == null) app.subtitleSources.chosen.identities(video.uri.toString()) else emptyList()
    val sources = chosen + if (remote != null) app.serverSubtitles.sources(video.uri.toString(), remote.second)
    else if (track == null) (listOf(video) + siblings.filter { SubtitleFiles.isSidecarFor(video.name, it.name) }).map { it.toString() }
    else track.cues.map { it.text }
    val key = JSONArray().put(1).put(JSONArray(sources))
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
        publish(Counted(cached))
        return@withContext
    }
    counting()
    val selected = track ?: readers.take({ scoringRank(visible(), true, order) }) {
        val tracks = app.subtitleSources.tracks(video.uri.toString()) + if (remote != null) {
            app.serverSubtitles.load(video.uri.toString(), remote.first, remote.second) {}
        } else {
            app.subtitleLoader.load(video, siblings, listOfNotNull(target, peek))
        }
        if (saved == "") null else tracks.firstOrNull { it.name == saved }
            ?: SubtitleFiles.pickPrimary(tracks, target)
    }
    if (selected == null || !SubtitleFiles.isJapanese(selected)) {
        publish(Counted(null))
        return@withContext
    }
    val full = analyseTrack(
        app, selected.cues.map { it.text }, { scoringRank(visible(), it, order) },
    ) { publish(Counted(it)) }
    publish(Counted(full))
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

/**
 * Counts the words of the whole library while it's open, so a card's figure is ready by the time
 * it's looked at. It waits its turn behind the cards on screen. [busy] while there's work to do.
 * Media servers are only asked about on a connection that isn't metered.
 */
internal class BackgroundScoring(private val app: App) {
    var busy by mutableStateOf(false)
        private set

    /** How much of the library has been looked at in this run, from 0 to 1. */
    var progress by mutableStateOf(0f)
        private set

    /** What has been looked at since the app started, so it isn't looked at again. */
    private val done = HashSet<String>()

    private class Item(val video: LibraryFile, val siblings: List<LibraryFile>, val server: ServerCopy?)

    /** Goes through every video in the media folder [root] and on the servers. Cancel to stop. */
    suspend fun run(dictionaries: Any, root: LibraryFile?) {
        try {
            progress = 0f
            // listed before any is counted, so that progress is out of the whole library
            val items = items(root)
            items.forEachIndexed { i, item ->
                count(item, dictionaries)
                progress = (i + 1f) / items.size
            }
        } finally {
            busy = false
        }
    }

    private suspend fun items(root: LibraryFile?): List<Item> {
        val items = mutableListOf<Item>()
        if (root != null) withContext(Dispatchers.IO) { walk(root, 4, items) }
        val metered = app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        if (metered) return items
        for (account in app.serverLibrary.accounts) {
            withContext(Dispatchers.IO) {
                if (app.serverLibrary.home(account) == null) app.serverLibrary.loadHome(account)
            }
            for (item in app.serverLibrary.home(account)?.items.orEmpty()) visit(ServerCopy(account, item), items, 4)
        }
        return items
    }

    private suspend fun walk(folder: LibraryFile, depth: Int, items: MutableList<Item>) {
        currentCoroutineContext().ensureActive()
        val files = LibraryFile.list(app, folder)
        files.filter { it.isVideo }.sortedBy { it.name }.forEach { items += Item(it, files, null) }
        if (depth > 0) files.filter { it.isDirectory }.sortedBy { it.name }.forEach { walk(it, depth - 1, items) }
    }

    private suspend fun visit(copy: ServerCopy, items: MutableList<Item>, depth: Int) {
        currentCoroutineContext().ensureActive()
        if (!app.serverLibrary.reachable(copy.account)) return
        if (copy.item.playable) {
            val key = app.serverKey(copy)
            items += Item(LibraryFile(android.net.Uri.parse(key), copy.item.name, false), emptyList(), copy)
            return
        }
        if (depth == 0) return
        val children = withContext(Dispatchers.IO) {
            if (app.serverLibrary.children(copy) == null) app.serverLibrary.loadChildren(copy)
            app.serverLibrary.children(copy)
        }
        for (child in children.orEmpty()) visit(ServerCopy(copy.account, child), items, depth - 1)
    }

    private suspend fun count(item: Item, dictionaries: Any) {
        currentCoroutineContext().ensureActive()
        val prefs = app.prefs
        val key = item.video.uri.toString()
        val look = listOf(key, prefs.targetLanguage, prefs.peekLanguage, prefs.trackChoice(key, "primary"), dictionaries).joinToString("|")
        if (look in done) return
        try {
            // behind every card, on screen or off it
            countVideo(app, item.video, item.siblings, null, item.server, Int.MAX_VALUE, { false }, counting = { busy = true }) {}
            done += look
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.logError("background word count", e)
        }
    }
}

/** Runs [BackgroundScoring] while the library is in front, starting again when what it counts may have changed. */
@Composable
internal fun ScoreInBackground(app: App, known: Set<String>?, root: LibraryFile?) {
    val setup by BundledDictionaries.status.collectAsState()
    if (known == null || setup != null) return
    val installs by CatalogDictionaries.installs.collectAsState()
    val dictionaries = installs.count { it.value == CatalogDictionaries.Install.Done }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(
        dictionaries, root, app.prefs.targetLanguage, app.prefs.peekLanguage,
        app.serverLibrary.accounts.filter { app.serverLibrary.reachable(it) }.map { it.id },
    ) {
        // not while the app is in the background
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            app.backgroundScoring.run(dictionaries, root)
        }
    }
}
