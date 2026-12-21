package app.mizune

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.mizune.anki.AnkiDroid
import app.mizune.dictionary.AndroidSql
import app.mizune.dictionary.BundledDictionaries
import app.mizune.dictionary.CatalogDictionaries
import app.mizune.dictionary.DictionaryDatabase
import app.mizune.dictionary.DictionaryLookup
import app.mizune.mining.MiningStore
import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerKeys
import app.mizune.servers.ServerStream
import app.mizune.servers.ServerSubtitles
import app.mizune.servers.StreamProxy
import app.mizune.servers.startPosition
import app.mizune.stats.UsageStats
import app.mizune.player.VideoSpeech
import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.sync.SpeechCache
import app.mizune.subs.sync.TrackTimings
import app.mizune.subs.SubtitleLoader
import app.mizune.ui.AnkiCards
import app.mizune.ui.BackgroundScoring
import app.mizune.ui.Appearance
import app.mizune.ui.MediaServers
import app.mizune.ui.ServerLibrary
import app.mizune.ui.SubtitleSources
import app.mizune.ui.ThumbnailStore
import app.mizune.update.AppUpdater
import java.util.concurrent.Executors

class App : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var dictionaryDatabase: DictionaryDatabase
        private set
    lateinit var lookup: DictionaryLookup
        private set
    lateinit var miningStore: MiningStore
        private set
    lateinit var subtitleLoader: SubtitleLoader
        private set
    lateinit var appearance: Appearance
        private set
    lateinit var thumbnails: ThumbnailStore
        private set
    lateinit var anki: AnkiCards
        private set
    lateinit var updater: AppUpdater
        private set
    lateinit var servers: MediaServers
        private set
    lateinit var serverLibrary: ServerLibrary
        private set
    lateinit var serverSubtitles: ServerSubtitles
        private set

    /** The subtitle sources added in Settings, and the subtitle files chosen for each video. */
    lateinit var subtitleSources: SubtitleSources
        private set

    private val speechCache by lazy { SpeechCache(java.io.File(cacheDir, "speech")) }

    /**
     * Where speech is in [video]'s sound, 100 times a second, from [source] for a media server's:
     * listened to once (which takes a while) and kept. Blocks; null when its sound can't be decoded.
     */
    fun videoSpeech(video: PlayerVideo, source: String?): FloatArray? {
        val uri = when (video) {
            is PlayerVideo.Local -> video.file.uri
            is PlayerVideo.Server -> source?.let(Uri::parse) ?: return null
        }
        return speechCache.get(speechIdentity(video)) { VideoSpeech.listen(this, uri, prefs.targetLanguage) }
    }

    /** [video]'s speech if its sound has been listened to already, or null; reads the disk. */
    fun cachedSpeech(video: PlayerVideo): FloatArray? = speechCache.cached(speechIdentity(video))

    private fun speechIdentity(video: PlayerVideo) = when (video) {
        is PlayerVideo.Local -> "${video.file.uri}|${video.file.length}|${video.file.lastModified}"
        is PlayerVideo.Server -> video.key
    }
    /** Counts known words through the whole library while it's open. */
    internal val backgroundScoring by lazy { BackgroundScoring(this) }
    /** The server page the library has open, if one. */
    var libraryPlace: app.mizune.servers.ServerPlace? = null
    fun serverKey(copy: ServerCopy) = ServerKeys.of(copy.account, copy.item.id)
    private val proxy = lazy { StreamProxy() }
    /** Where the player and the card cutter read a media server's videos from. */
    val streams: StreamProxy get() = proxy.value
    /** What media servers are told about playback, one at a time and in order. */
    private val reports = Executors.newSingleThreadExecutor { Thread(it, "server-reports").apply { isDaemon = true } }

    /** Runs [work], which tells a media server something, after what was told before it. */
    fun tellServer(what: String, work: () -> Unit) {
        reports.execute { runCatching(work).onFailure { logError(what, it) } }
    }

    /** One showing of a media server's video. */
    fun serverStream(copy: ServerCopy, fromStart: Boolean = false) = ServerStream(
        copy,
        connect = { servers.server(copy.account) },
        proxy = { streams },
        from = {
            if (fromStart) 0.0 else startPosition(prefs.position(ServerKeys.of(copy.account, copy.item.id)), it.position, it.played)
        },
        report = ::tellServer,
        changed = serverLibrary::changed,
        cutting = { anki.isBusy },
        logError = ::logError,
    )

    /** The name servers list this sign-in under: the device's own, or its model. */
    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun openInBrowser(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Appends a non-fatal error to files/errors.log (the system log isn't always available). */
    fun logError(context: String, error: Throwable) {
        runCatching {
            val file = java.io.File(filesDir, "errors.log")
            if (file.length() > 256 * 1024) file.delete()
            file.appendText("${java.util.Date()} $context\n${error.stackTraceToString()}\n")
        }
    }

    /** Counts this install as using the app, at most once a day; see core's UsageStats. */
    private fun sendUsageStats() {
        val stats = UsageStats(BuildConfig.ANALYTICS_MEASUREMENT_ID, BuildConfig.ANALYTICS_API_SECRET)
        val now = System.currentTimeMillis()
        if (!stats.configured || !prefs.usageStats || now - prefs.usageStatsSentAt < 20 * 60 * 60 * 1000L) return
        Thread({
            val sent = stats.appOpen(prefs.installId, "android", android.os.Build.VERSION.RELEASE, BuildConfig.VERSION_NAME)
            if (sent) prefs.usageStatsSentAt = now
        }, "usage-stats").apply { isDaemon = true }.start()
    }

    override fun onCreate() {
        super.onCreate()
        // keep the last crash on disk (the system log isn't always available)
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { java.io.File(filesDir, "last_crash.txt").writeText(error.stackTraceToString()) }
            defaultHandler?.uncaughtException(thread, error)
        }
        prefs = Prefs(this)
        dictionaryDatabase = DictionaryDatabase { AndroidSql(this, "dictionaries.db") }
        lookup = DictionaryLookup(dictionaryDatabase)
        miningStore = MiningStore(java.io.File(filesDir, "mined_cards.jsonl"))
        subtitleLoader = SubtitleLoader(this)
        appearance = Appearance(prefs)
        thumbnails = ThumbnailStore(this)
        anki = AnkiCards(
            connect = { AnkiDroid(this) },
            target = prefs::cardTarget,
            mediaDir = java.io.File(cacheDir, "anki"),
            logError = ::logError,
        )
        updater = AppUpdater(this).apply { start() }
        servers = MediaServers(
            prefs, keystoreSecrets(this), BuildConfig.VERSION_NAME, ::deviceName, ::openInBrowser, logError = ::logError,
        )
        serverLibrary = ServerLibrary(servers, java.io.File(cacheDir, "servers"), ::logError)
        serverSubtitles = subtitleLoader.serverSubtitles(prefs, ::logError)
        subtitleSources = SubtitleSources(
            prefs, keystoreSecrets(this), ChosenSubtitles(java.io.File(filesDir, "chosen-subtitles")), TrackTimings(java.io.File(filesDir, "track-timings")),
            "Mizune/${BuildConfig.VERSION_NAME} (Android)", { listOfNotNull(prefs.targetLanguage, prefs.peekLanguage) }, ::logError,
        )
        sendUsageStats()
        Thread {
            dictionaryDatabase.deleteIncomplete()
            synchronized(CatalogDictionaries.imports) {
                // (it downloads while the bundled JMdict goes in, and goes in after it)
                CatalogDictionaries.fetchDefaults(this, dictionaryDatabase)
                BundledDictionaries.installMissing(this, dictionaryDatabase)
            }
        }.start()
    }
}
