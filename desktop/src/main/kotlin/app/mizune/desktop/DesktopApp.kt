package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mizune.anki.AnkiConnect
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.download
import app.mizune.dictionary.DictionaryDatabase
import app.mizune.dictionary.DictionaryLookup
import app.mizune.dictionary.JdbcSql
import app.mizune.dictionary.YomitanImporter
import app.mizune.servers.ClientInfo
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.servers.MediaServer
import app.mizune.servers.Playback
import app.mizune.servers.RemoteSubtitle
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerSignedOut
import app.mizune.servers.StreamProxy
import app.mizune.stats.UsageStats
import app.mizune.subs.CuedTrack
import app.mizune.subs.EmbeddedSubtitleCache
import app.mizune.subs.ImageSubtitleTrack
import app.mizune.subs.PictureIndex
import app.mizune.subs.ImageSubtitles
import app.mizune.subs.MatroskaSubtitleExtractor
import app.mizune.subs.Mp4SubtitleExtractor
import app.mizune.subs.SubtitleEncoding
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.extractEmbedded
import app.mizune.ui.AnkiCards
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** App-wide services: settings, the dictionary, subtitle loading, Anki, updates. */
class DesktopApp(
    val dataDir: File = AppDirs.data,
    private val cacheDir: File = AppDirs.cache,
    val settings: Settings = Settings(),
    serverSecrets: ServerSecrets = ServerSecrets.system(dataDir),
    connectServer: (ServerAccount, String, ClientInfo) -> MediaServer = ::mediaServer,
) {
    val database = DictionaryDatabase { JdbcSql("jdbc:sqlite:" + File(dataDir, "dictionaries.db").path) }
    val lookup = DictionaryLookup(database)
    internal var dictionaryChanges by mutableStateOf(0)
    internal val comprehensionCache = ComprehensionCache(File(cacheDir, "comprehension"))
    private val subtitleCache = EmbeddedSubtitleCache(File(cacheDir, "subtitles"))
    val thumbnails: Thumbnails = Thumbnails(cacheDir) { servers.server(it) }
    /**
     * The library folder, or place on a media server, whose large picture is under the header bar right now, or null: the bar
     * goes clear over it, and the window's own buttons light. Each folder clears only its own, so
     * the one sliding out can't undo the one sliding in.
     */
    var pictureUnderHeader by mutableStateOf<Any?>(null)
    val anki = AnkiCards(
        connect = { AnkiConnect(settings.ankiUrl) },
        target = settings::cardTarget,
        mediaDir = File(cacheDir, "anki"),
        logError = ::logError,
        asksAboutDuplicates = true,
        startAnki = AnkiLauncher::open,
    )
    /** Where the settings' card preview puts a card's pages and Anki's media for the system's web engine. */
    internal val cardPreviewDir = File(cacheDir, "card-preview")
    /** Started by main, so tests never touch the feed. */
    val updater = Updater(cacheDir, dataDir, automatic = { settings.autoUpdate }, logError = ::logError)
    val servers = MediaServers(settings, serverSecrets, logError = ::logError, connect = connectServer)
    internal val serverLibrary = ServerLibrary(servers, File(cacheDir, "servers"), ::logError)
    private val proxy = lazy { StreamProxy() }
    /** Where the player and the card cutter read a media server's videos from. */
    val streams: StreamProxy get() = proxy.value
    /** What media servers are told about playback, one at a time and in order. */
    private val reports = Executors.newSingleThreadExecutor { Thread(it, "server-reports").apply { isDaemon = true } }
    private val usageStats = UsageStats(ANALYTICS_MEASUREMENT_ID, ANALYTICS_API_SECRET)

    /**
     * Counts this install as using the app: once the welcome is done (so turning the counts off
     * there sends nothing at all), then once a day while it stays open. Started by main.
     */
    fun startUsageStats() {
        if (!usageStats.configured) return
        Thread({
            while (!settings.onboarded) Thread.sleep(30_000)
            while (true) {
                if (settings.usageStats) {
                    val platform = when {
                        isMac -> "macos"
                        isWindows -> "windows"
                        else -> "linux"
                    }
                    usageStats.appOpen(settings.installId, platform, System.getProperty("os.version"), APP_VERSION)
                }
                Thread.sleep(24 * 60 * 60 * 1000L)
            }
        }, "usage-stats").apply { isDaemon = true }.start()
    }

    private val _setupStatus = MutableStateFlow<String?>(null)
    /** Progress while a bundled dictionary is being installed, else null. */
    val setupStatus: StateFlow<String?> = _setupStatus.asStateFlow()

    /** A session on [player] for [video], which for a media server's video also asks the server for it. */
    fun session(player: MpvPlayer, video: Video) =
        PlayerSession(settings, player, video, (video as? ServerVideo)?.let { ServerStream(this, it) })

    /** Sends something to a media server in the background. A failure is logged, never shown. */
    internal fun tellServer(what: String, work: () -> Unit) {
        runCatching { reports.execute { runCatching(work).onFailure { logError(what, it) } } }
    }

    /** As the app quits: what servers are still being told gets a moment to arrive. */
    fun close() {
        reports.shutdown()
        runCatching { reports.awaitTermination(3, TimeUnit.SECONDS) }
        if (proxy.isInitialized()) streams.close()
    }

    fun logError(context: String, error: Throwable) {
        runCatching {
            val file = File(dataDir, "errors.log")
            if (file.length() > 256 * 1024) file.delete()
            file.appendText("${java.util.Date()} $context\n${error.stackTraceToString()}\n")
        }
    }

    /** One import at a time: the bundled JMdict on first launch, then whatever's downloaded. */
    private val imports = Any()

    /** Where each dictionary [installFromCatalog] was asked for has got to. */
    sealed interface CatalogInstall {
        data object Queued : CatalogInstall
        data class Downloading(val fraction: Float) : CatalogInstall
        data class Importing(val terms: Int) : CatalogInstall
        data object Done : CatalogInstall
        data class Failed(val message: String) : CatalogInstall
    }

    private val _catalogInstalls = MutableStateFlow<Map<String, CatalogInstall>>(emptyMap())
    val catalogInstalls: StateFlow<Map<String, CatalogInstall>> = _catalogInstalls.asStateFlow()

    /** Downloads and imports [entries] one after another in the background, skipping any already under way. */
    fun installFromCatalog(entries: List<DictionaryCatalog.Entry>) {
        // (one that's in may be asked for again, having been removed since)
        val todo = entries.filter { val state = _catalogInstalls.value[it.id]; state == null || state is CatalogInstall.Failed || state == CatalogInstall.Done }
        if (todo.isEmpty()) return
        _catalogInstalls.update { it + todo.map { entry -> entry.id to CatalogInstall.Queued } }
        Thread({ todo.forEach(::install) }, "dictionary-install").apply { isDaemon = true }.start()
    }

    private fun install(entry: DictionaryCatalog.Entry) {
        fun status(state: CatalogInstall) = _catalogInstalls.update { it + (entry.id to state) }
        val zip = File(cacheDir, "dictionaries/${entry.id}.zip")
        try {
            // (in already: asked for twice, the second as the first landed)
            if (DictionaryCatalog.installed(entry, database.dictionaries()) != null) return status(CatalogInstall.Done)
            DictionaryCatalog.download(entry, zip) { status(CatalogInstall.Downloading(it)) }
            status(CatalogInstall.Queued)
            synchronized(imports) {
                status(CatalogInstall.Importing(0))
                val info = YomitanImporter(database).import(zip.name, { status(CatalogInstall.Importing(it.terms)) }) { zip.inputStream() }
                if (entry == DictionaryCatalog.JITENDEX) {
                    // first in the results, in place of the JMdict it builds on
                    repeat(database.dictionaries().indexOfFirst { it.id == info.id }) { database.move(info.id, -1) }
                    database.dictionaries().filter { it.title.startsWith(DictionaryCatalog.JMDICT_PREFIX) }
                        .forEach { database.setEnabled(it.id, false) }
                }
            }
            if (entry.recommended) settings.defaultLanded(entry)
            status(CatalogInstall.Done)
        } catch (e: Exception) {
            logError("install ${entry.id}", e)
            status(CatalogInstall.Failed(e.message ?: e.toString()))
        } finally {
            zip.delete()
        }
    }

    /**
     * On a new install the default dictionaries, the frequency list and the names, are downloaded
     * by themselves, as nothing lets them be bundled: asked for at each start until they're in.
     * They download while the bundled JMdict goes in, and go in after it.
     */
    private fun fetchDefaults() {
        val installed = database.dictionaries()
        val wanted = DictionaryCatalog.DEFAULTS.filter { entry ->
            if (!settings.onboarded) settings.wantDefault(entry)
            val there = settings.defaultWanted(entry) && DictionaryCatalog.installed(entry, installed) != null
            if (there) settings.defaultLanded(entry)
            settings.defaultWanted(entry)
        }
        if (wanted.isNotEmpty()) installFromCatalog(wanted)
    }

    /** Removes interrupted imports, installs bundled dictionaries not yet installed, and sends for the default ones on a new install. Slow; call off the UI thread. */
    fun prepareDictionaries() = synchronized(imports) {
        database.deleteIncomplete()
        fetchDefaults()
        for (name in BUNDLED) {
            if (settings.isBundledInstalled(name)) continue
            val label = name.removeSuffix(".zip").replace('_', ' ')
            val resource = "/dictionaries/$name"
            if (javaClass.getResource(resource) == null) continue
            try {
                _setupStatus.value = "Setting up $label…"
                YomitanImporter(database).import(name, { progress ->
                    _setupStatus.value = "Setting up $label… ${progress.terms} terms"
                }) { javaClass.getResourceAsStream(resource)!! }
                settings.setBundledInstalled(name)
            } catch (e: Exception) {
                logError("bundled $name", e)
                _setupStatus.value = "Couldn't set up $label: ${e.message}"
                return@synchronized
            }
        }
        _setupStatus.value = null
    }

    /**
     * Sidecar subtitles next to [item], and the text tracks embedded in it in languages they don't
     * cover. For a media server's video, the text tracks its server gives: [playback] is how the
     * server said to play it, asked for here when the caller doesn't have it.
     */
    fun loadSubtitles(item: Video, playback: Playback? = null): List<SubtitleTrack> = loadSubtitles(item, playback) {}

    /** As [loadSubtitles], telling [problem] why any of a server video's tracks are missing. */
    internal fun loadSubtitles(item: Video, playback: Playback?, problem: (SubtitleProblem) -> Unit): List<SubtitleTrack> =
        when (item) {
            is LocalVideo -> loadSubtitles(item.file)
            is ServerVideo -> loadSubtitles(item, playback ?: serverPlayback(item), problem)
        }

    private fun server(video: ServerVideo): MediaServer = servers.server(video.account) ?: throw ServerSignedOut()

    /** How [video]'s server says to play it. Asks the server, so call it off the UI thread. */
    fun serverPlayback(video: ServerVideo): Playback = server(video).playback(video.item.id)

    /** Tracks that aren't kept, as some are still to be had. */
    private class NotKept(val tracks: List<SubtitleTrack>) : Exception()

    private fun loadSubtitles(video: ServerVideo, playback: Playback, problem: (SubtitleProblem) -> Unit): List<SubtitleTrack> = try {
        val server = server(video)
        val text = playback.subtitles.filterNot(RemoteSubtitle::picture)
        // tracks the server won't give, which are read out of the video itself
        var inside = if (server.givesEmbeddedText) emptyList() else text.filterNot(RemoteSubtitle::external)
        if (inside.isNotEmpty() && !playback.isMatroska && !playback.isMp4) {
            problem(SubtitleProblem.NotReadableContainer)
            inside = emptyList()
        }
        subtitleCache.load("${video.key}|${playback.version}|$SERVER_TRACKS") {
            val tracks = mutableListOf<SubtitleTrack>()
            var failure: Exception? = null
            var missing = false
            fun failed(e: Exception) {
                logError("media server subtitles ${video.key}", e)
                failure = e
                problem(SubtitleProblem.of(e))
            }
            // two tracks of one title and language still have to be told apart
            fun add(index: Int, track: SubtitleTrack) {
                tracks += if (tracks.none { it.name == track.name }) track
                else SubtitleTrack("$index ${track.name}", track.language, track.cues)
            }
            for (remote in text - inside.toSet()) {
                try {
                    val given = server.subtitleText(playback, remote) ?: continue
                    add(remote.index, SubtitleFiles.parseSidecar(given.fileName, given.text) ?: continue)
                } catch (e: Exception) {
                    failed(e)
                }
            }
            if (inside.isNotEmpty()) {
                try {
                    val file = playback.ranges()
                    val wanted = inside.map { playback.wanted(it) }
                    val read = if (playback.isMp4) Mp4SubtitleExtractor(file).extractWanted(wanted)
                    else MatroskaSubtitleExtractor(file).extractCued(wanted)
                    for ((remote, found) in inside.zip(read)) {
                        if (found is CuedTrack.Text) {
                            add(remote.index, found.track)
                        } else {
                            missing = true
                            problem(if (found == CuedTrack.Uncued) SubtitleProblem.Uncued else SubtitleProblem.Unreadable)
                        }
                    }
                } catch (e: Exception) {
                    failed(e)
                }
            }
            if (tracks.isEmpty()) failure?.let { throw it }
            // nothing at all isn't kept either, so subtitles added on the server are found next time
            if (tracks.isEmpty() || failure != null || missing) throw NotKept(tracks)
            tracks
        }
    } catch (e: NotKept) {
        e.tracks
    }

    /**
     * Why the server's picture subtitles can't be read, where it has some in the study or peek
     * language and no track among [text] is in that language. Null for tracks that can be read.
     */
    internal fun pictureSubtitleNote(playback: Playback, text: List<SubtitleTrack>): String? {
        val languages = listOfNotNull(settings.targetLanguage, settings.peekLanguage)
        val pictures = playback.subtitles.filter { track ->
            val language = SubtitleFiles.codeForTag(track.language)
            track.picture && language != null && language in languages && text.none { SubtitleFiles.isLanguage(it, language) }
        }
        val readable = pictures.filter { !it.external && ImageSubtitles.reads(it.codec) }
        return when {
            pictures.isEmpty() -> null
            readable.isEmpty() -> "Mizune can only read picture subtitles that are PGS, VobSub or DVB tracks inside the video."
            readable.none { ImageSubtitles.model(SubtitleFiles.codeForTag(it.language)!!) != null } ->
                "Mizune can only read picture subtitles in English and Japanese."
            else -> null
        }
    }

    private fun loadSubtitles(video: File): List<SubtitleTrack> {
        val languages = listOfNotNull(settings.targetLanguage, settings.peekLanguage)
        val sidecars = sidecarsFor(video).mapNotNull {
            SubtitleFiles.parseSidecar(it.name, SubtitleEncoding.decode(it.readBytes(), it.name, languages))
        }
        if (!SubtitleFiles.hasReadableTracks(video.name)) return sidecars
        val embedded = runCatching {
            subtitleCache.load(identity(video)) {
                RandomAccessFile(video, "r").use { SubtitleFiles.extractEmbedded(video.name, it.channel) }
            }
        }.getOrElse {
            // the files beside it still play
            if (sidecars.isEmpty()) throw it
            logError("embedded subtitles $video", it)
            emptyList()
        }
        return SubtitleFiles.withEmbedded(sidecars, embedded)
    }

    /**
     * [item]'s image (PGS, VobSub and DVB) subtitles in the target and peek languages, when no text track in
     * [text] covers them: ready at once with their timing, their text read by OCR as they're
     * played (see [app.mizune.subs.PictureLines]) and kept for next time. Scans
     * the file, so call it off the UI thread; the tracks are closed with the session. A media
     * server's video has only the timing and the lines near the one playing fetched, and [problem]
     * is told why its pictures can't be found.
     */
    internal fun openPictureTracks(
        item: Video,
        text: List<SubtitleTrack>,
        playback: Playback? = null,
        problem: (SubtitleProblem) -> Unit = {},
    ): List<SubtitleTrack> = when (item) {
        is LocalVideo -> openPictureTracks(item.file, text)
        is ServerVideo -> openServerPictures(item, text, playback ?: serverPlayback(item), problem)
    }

    /** The study and peek languages that pictures would have to supply. */
    private fun pictureLanguages(text: List<SubtitleTrack>) =
        listOfNotNull(settings.targetLanguage, settings.peekLanguage).filter { code ->
            ImageSubtitles.model(code) != null && text.none { SubtitleFiles.isLanguage(it, code) }
        }

    private fun openPictureTracks(video: File, text: List<SubtitleTrack>): List<SubtitleTrack> {
        if (!SubtitleFiles.isMatroska(video.name)) return emptyList()
        val languages = pictureLanguages(text)
        if (languages.isEmpty()) return emptyList()
        val images = RandomAccessFile(video, "r").use { MatroskaSubtitleExtractor(it.channel).extractAll().second }
        return ocr(identity(video), ImageSubtitles.tracksToRead(text, images, languages))
    }

    private fun openServerPictures(
        video: ServerVideo,
        text: List<SubtitleTrack>,
        playback: Playback,
        problem: (SubtitleProblem) -> Unit,
    ): List<SubtitleTrack> {
        val languages = pictureLanguages(text)
        val inside = playback.subtitles.filter {
            it.picture && !it.external && ImageSubtitles.reads(it.codec) && SubtitleFiles.codeForTag(it.language) in languages
        }
        if (inside.isEmpty()) return emptyList()
        if (!playback.isMatroska) {
            problem(SubtitleProblem.NotMatroska)
            return emptyList()
        }
        val identity = "${video.key}|${playback.version}"
        val file = playback.ranges()
        var missing: SubtitleProblem? = null
        var found = emptyList<PictureIndex>()
        try {
            // which tracks are read goes by the languages in settings, which can change
            found = subtitleCache.pictures("$identity|${inside.map { it.index }}") {
                val read = MatroskaSubtitleExtractor(file).extractCued(inside.map { playback.wanted(it) })
                if (CuedTrack.Uncued in read) missing = SubtitleProblem.Uncued
                else if (read.any { it !is CuedTrack.Picture }) missing = SubtitleProblem.Unreadable
                val indexes = read.filterIsInstance<CuedTrack.Picture>().map { it.index }
                // a set with a track missing isn't kept
                if (missing != null) throw NotKeptPictures(indexes)
                indexes
            }
        } catch (e: NotKeptPictures) {
            found = e.tracks
        }
        missing?.let(problem)
        // a source for each block, so a long showing doesn't use up one budget
        val images = found.map { index -> index.open { at, length -> playback.ranges().bytes(at, length) } }
        return ocr(identity, ImageSubtitles.tracksToRead(text, images, languages))
    }

    private class NotKeptPictures(val tracks: List<PictureIndex>) : Exception()

    private fun ocr(identity: String, tracks: List<ImageSubtitleTrack>): List<SubtitleTrack> = tracks.map { track ->
        val model = ImageSubtitles.model(track)!!
        ImageSubtitles.open(
            track,
            newRecognizer = { TesseractRecognizer(TesseractRecognizer.dataDir(cacheDir, listOf(model)), model) },
            store = subtitleCache.lineStore("$identity|ocr|${track.name}|${track.lineCount}"),
        )
    }

    /** What [item]'s subtitles are read from, which changes when they may have. */
    internal fun subtitleSources(item: Video, playback: Playback? = null): List<String> = when (item) {
        is LocalVideo -> listOf(identity(item.file)) + sidecarsFor(item.file).map(::identity)
        is ServerVideo -> listOf(item.key, (playback ?: serverPlayback(item)).version.orEmpty(), SERVER_TRACKS)
    }

    private fun sidecarsFor(video: File): List<File> = video.parentFile?.listFiles().orEmpty()
        .filter { SubtitleFiles.isSidecarFor(video.name, it.name) && it.isFile }
        .sortedBy { it.name }

    private fun identity(video: File) = "${video.absolutePath}|${video.length()}|${video.lastModified()}"

    companion object {
        private val BUNDLED = listOf("JMdict_english.zip")
        /** Changes with what's read of a server video's subtitles, so what was kept before is read again. */
        private const val SERVER_TRACKS = "embedded-mp4"
    }
}
