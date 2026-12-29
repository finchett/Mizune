package app.mizune.desktop

import app.mizune.ui.FrequencyPalette
import app.mizune.ui.comprehensionTargets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mizune.anki.AnkiConnect
import app.mizune.anki.AnkiException
import app.mizune.anki.CardFormat
import app.mizune.anki.CardFormats
import app.mizune.anki.CardSource
import app.mizune.anki.CardTarget
import app.mizune.anki.MizuneNoteType
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.library.RecentVideos
import app.mizune.library.Titles
import app.mizune.library.isVideoName
import app.mizune.servers.KeptProgress
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerStore
import app.mizune.subs.sources.SourceStore
import app.mizune.subs.sources.SubtitleSource
import app.mizune.ui.AppTheme
import app.mizune.ui.ThemeFamily
import app.mizune.ui.ThemeMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.prefs.Preferences

/** Where the app keeps its database and caches, per OS convention. */
object AppDirs {
    val data: File by lazy {
        val home = System.getProperty("user.home")
        val os = System.getProperty("os.name").lowercase()
        val dir = when {
            os.contains("mac") -> File(home, "Library/Application Support/Mizune")
            os.contains("win") -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "Mizune")
            else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "mizune")
        }
        dir.apply { mkdirs() }
    }

    val cache: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("mac") -> File(home, "Library/Caches/Mizune")
            os.contains("win") -> File(data, "cache")
            else -> File(System.getenv("XDG_CACHE_HOME") ?: "$home/.cache", "mizune")
        }
        dir.apply { mkdirs() }
    }
}

/**
 * User settings and per-video state, in java.util.prefs (plist on macOS, registry on Windows,
 * ~/.java on Linux). Settings the UI reads are Compose state so changes apply immediately.
 * -Dmizune.prefs=<node> keeps a separate set in place of the app's own, to try a first launch.
 */
class Settings(node: String = System.getProperty("mizune.prefs") ?: "app/mizune") : ServerStore, KeptProgress, SourceStore {
    private val prefs = Preferences.userRoot().node(node)
    private val videos = prefs.node("videos")

    /**
     * The theme family, and whether it's shown light, dark or as the system is. Before families
     * there was one theme, or none to follow the system, kept as "theme"; that carries over.
     */
    var themeFamily by mutableStateOf(
        ThemeFamily.entries.firstOrNull { it.name == prefs.get("theme_family", null) }
            ?: oldTheme()?.let(ThemeFamily::of) ?: ThemeFamily.Jade,
    )
        private set
    var themeMode by mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == prefs.get("theme_mode", null) }
            ?: oldTheme()?.let { if (ThemeFamily.of(it).dark == it) ThemeMode.Dark else ThemeMode.Light } ?: ThemeMode.Auto,
    )
        private set

    private fun oldTheme() = AppTheme.entries.firstOrNull { it.name == prefs.get("theme", null) }

    /** The app icon in the Dock, and on Windows and Linux the window's: light, dark, or as the theme is. */
    var appIcon by mutableStateOf(AppIcon.entries.firstOrNull { it.name == prefs.get("app_icon", null) } ?: AppIcon.Light)
        private set

    var subtitleSize by mutableStateOf(prefs.getFloat("subtitle_size", 30f))
        private set
    var panelFraction by mutableStateOf(prefs.getFloat("panel_fraction", 0.36f))
        private set
    var autoPause by mutableStateOf(prefs.getBoolean("auto_pause", false))
        private set
    var pauseOnLookup by mutableStateOf(prefs.getBoolean("pause_on_lookup", true))
        private set
    var frequencyColours by mutableStateOf(prefs.getBoolean("frequency_colours", true))
        private set
    var highlightWithAnki by mutableStateOf(prefs.getBoolean("underline_new_words", true))
        private set
    var showComprehension by mutableStateOf(prefs.getBoolean("show_comprehension", false))
        private set
    var comprehensionTarget by mutableIntStateOf(prefs.getInt("comprehension_target", 90).takeIf { it in comprehensionTargets } ?: 90)
        private set
    internal var deckRefresh by mutableStateOf(0)
        private set
    var matureOnly by mutableStateOf(prefs.getBoolean("subtitle_mature_only", true))
        private set
    internal var frequencyPalette by mutableStateOf(readPalette())
        private set

    /**
     * Lookups for people outside the deep end: a word's reading and the meaning its line uses, with
     * Save word and More, and the study panel as a running transcript ([Transcript]).
     */
    var simpleLookup by mutableStateOf(prefs.getBoolean("simple_lookup", false))
        private set
    var copyLines by mutableStateOf(prefs.getBoolean("copy_lines", false))
        private set
    var scrollbars by mutableStateOf(prefs.getBoolean("show_scrollbars", false))
        private set
    var libraryRoot by mutableStateOf(prefs.get("library_root", null))
        private set
    /** Each video's place in its folder, on its thumbnail. */
    var episodeNumbers by mutableStateOf(prefs.getBoolean("episode_numbers", true))
        private set
    /** Show and folder names without release tags, and episodes as "Episode 1" (see [Titles]). */
    var tidyNames by mutableStateOf(prefs.getBoolean("tidy_names", true))
        private set
    /** Continue watching at the top of the library. */
    var continueWatching by mutableStateOf(prefs.getBoolean("continue_watching", true))
        private set
    /**
     * What was being watched, large across the top of the library and of each folder, under the
     * header bar: the video last stopped partway, or a folder's episode to watch next.
     */
    var largePictures by mutableStateOf(prefs.getBoolean("large_pictures", true))
        private set
    /** How far through each video and folder the library shows: how many are watched, and, each on its own, ticks, videos' lines and folders' slices. */
    var showProgress by mutableStateOf(prefs.getBoolean("show_progress", true))
        private set
    var progressChecks by mutableStateOf(prefs.getBoolean("progress_checks", true))
        private set
    var videoProgress by mutableStateOf(prefs.getBoolean("video_progress", true))
        private set
    var folderProgress by mutableStateOf(prefs.getBoolean("folder_progress", false))
        private set
    /** New versions download and go in by themselves; off, they wait to be asked for ([Updater]). */
    var autoUpdate by mutableStateOf(prefs.getBoolean("auto_update", true))
        private set
    /** A new version is shown in the library's header, not only in Settings. */
    var updatesInHeader by mutableStateOf(prefs.getBoolean("updates_in_header", true))
        private set
    /**
     * Chrome and Firefox may start Mizune for the browser extension ([BrowserRegistration]). On
     * from the start, so the extension finds the app once it's been opened, in whichever order
     * the two were installed.
     */
    var browserExtension by mutableStateOf(prefs.getBoolean("browser_extension", true))
        private set
    /**
     * The study panel put away (Full): the video takes the window, the line goes over it, and the
     * controls keep out of sight until the pointer reaches an edge.
     */
    var panelHidden by mutableStateOf(prefs.getBoolean("panel_hidden", false))
        private set
    /** Crop the video to fill its area (mpv panscan) instead of letterboxing. */
    var videoFill by mutableStateOf(prefs.getBoolean("video_fill", false))
        private set
    /** The player's volume, 0 to 100, kept from one video to the next. */
    var volume by mutableStateOf(prefs.getInt("volume", 100))
        private set
    var muted by mutableStateOf(prefs.getBoolean("muted", false))
        private set
    /** Anime4K on the video, and how heavy. */
    var anime4kPreset by mutableStateOf(
        Anime4K.Preset.entries.firstOrNull { it.name == prefs.get("anime4k_preset", null) } ?: Anime4K.Preset.OFF,
    )
        private set
    /** Advanced: Anime4K's mode, or null to follow each video's resolution. */
    var anime4kMode by mutableStateOf(Anime4K.Mode.entries.firstOrNull { it.name == prefs.get("anime4k_advanced_mode", null) })
        private set
    /** Whether Anime4K runs its lighter networks, with Auto settled. */
    val anime4kFast: Boolean get() = Anime4K.fast(anime4kPreset, Anime4K.hardware)
    /** Video and panel as separate rounded cards with a gap between them; on by default on macOS. */
    var roundedCorners by mutableStateOf(prefs.getBoolean("rounded_corners", isMac))
        private set
    /** Language being studied: its subtitles are the line. */
    var targetLanguage by mutableStateOf(prefs.get("target_language", "ja"))
        private set
    /** Language shown while peeking, or null for none. */
    var peekLanguage by mutableStateOf(prefs.get("peek_language", "en").ifEmpty { null })
        private set
    /** Whether a peek language (or none) has been chosen, rather than English by default. */
    val peekLanguageChosen: Boolean get() = prefs.get("peek_language", null) != null

    // --- Anki ---

    /** Making Anki cards from the player: off until turned on in settings. */
    var ankiEnabled by mutableStateOf(prefs.getBoolean("anki_enabled", true))
        private set
    /** Where AnkiConnect listens. */
    var ankiUrl by mutableStateOf(prefs.get("anki_url", AnkiConnect.DEFAULT_URL))
        private set
    /** Mizune's own deck and note type (made in Anki when first needed) until others are chosen. */
    var ankiDeck: String by mutableStateOf(prefs.get("anki_deck", MizuneNoteType.DECK))
        private set

    /** Null follows the card destination. An explicit selection stays put when that changes. */
    var subtitleDecks by mutableStateOf(readDecks())
        private set
    val decksToCheck: Set<String> get() = subtitleDecks ?: setOf(ankiDeck)

    fun updateSubtitleDecks(names: Set<String>?) {
        if (names == null) prefs.remove("subtitle_decks") else prefs.put("subtitle_decks", JSONArray(names).toString())
        subtitleDecks = names?.toSet()
    }

    var ankiNoteType: String by mutableStateOf(prefs.get("anki_note_type", MizuneNoteType.NAME))
        private set
    /** Tags for new cards, separated by spaces. */
    var ankiTags by mutableStateOf(prefs.get("anki_tags", "mizune"))
        private set
    /** Ask before adding a card the deck has already; off, it just goes in again. */
    var ankiWarnDuplicates by mutableStateOf(prefs.getBoolean("anki_warn_duplicates", true))
        private set
    /** Seconds of audio kept before and after the line. */
    var ankiAudioPadding by mutableStateOf(prefs.getDouble("anki_audio_padding", 0.3))
        private set
    /** The screenshot moves: the whole line, animated, instead of the one frame on screen. */
    var ankiImageAnimated by mutableStateOf(prefs.getBoolean("anki_image_animated", true))
        private set
    /** Height of the screenshot in pixels. */
    var ankiImageHeight by mutableStateOf(prefs.getInt("anki_image_height", 360))
        private set
    /** The fields of each note type used so far, so switching back keeps its setup. */
    private var ankiFormats by mutableStateOf(runCatching { JSONObject(prefs.get("anki_formats", "{}")) }.getOrElse { JSONObject() })

    // Re-read cached note fields if a mapping changes, including a non-destination note type.
    internal val wordMappingKey: Any get() = ankiFormats

    /** How the chosen note type's fields are filled, once set up. */
    val ankiFormat: CardFormat?
        get() = cardFormat(ankiNoteType)

    /** Read each note type's saved mapping without changing the type used to make cards. */
    fun wordField(noteType: String, fields: List<String>): String? {
        val saved = cardFormat(noteType)
        return if (saved != null) saved.fields.entries.firstOrNull { it.value == CardSource.Word && it.key in fields }?.key
        else CardFormats.wordField(fields)
    }

    /** Where new cards go, or an [AnkiException] saying what still has to be chosen. */
    fun cardTarget(): CardTarget {
        val format = ankiFormat ?: throw AnkiException("Set up the fields of $ankiNoteType under Settings › Anki")
        return CardTarget(format, ankiDeck, ankiTags.split(' ', '\u3000').filter { it.isNotBlank() }, allowDuplicates = !ankiWarnDuplicates)
    }

    /** [noteType]'s fields as saved; Mizune's own as they come until changed. */
    fun cardFormat(noteType: String): CardFormat? =
        ankiFormats.optJSONObject(noteType)?.let { CardFormats.upgrade(CardFormat.fromJson(noteType, it.toString())) }
            ?: MizuneNoteType.FORMAT.takeIf { noteType == MizuneNoteType.NAME }

    fun saveCardFormat(format: CardFormat) {
        val all = JSONObject(ankiFormats.toString()).put(format.noteType, JSONObject(format.toJson()))
        ankiFormats = all
        prefs.put("anki_formats", all.toString())
    }

    /** Gives [noteType] a source for each of [fieldNames]: as saved where it still fits, otherwise suggested. */
    fun fillCardFormat(noteType: String, fieldNames: List<String>) {
        val saved = cardFormat(noteType)
        val filled = CardFormats.fill(saved, noteType, fieldNames)
        if (filled.fields != saved?.fields) saveCardFormat(filled)
    }

    fun updateAnkiEnabled(value: Boolean) { ankiEnabled = value; prefs.putBoolean("anki_enabled", value) }
    fun updateAnkiUrl(value: String) { ankiUrl = value; prefs.put("anki_url", value) }
    fun updateAnkiDeck(value: String) { ankiDeck = value; prefs.put("anki_deck", value) }
    fun updateAnkiNoteType(value: String) { ankiNoteType = value; prefs.put("anki_note_type", value) }
    fun updateAnkiTags(value: String) { ankiTags = value; prefs.put("anki_tags", value) }
    fun updateAnkiWarnDuplicates(value: Boolean) { ankiWarnDuplicates = value; prefs.putBoolean("anki_warn_duplicates", value) }
    fun updateAnkiAudioPadding(value: Double) { ankiAudioPadding = value; prefs.putDouble("anki_audio_padding", value) }
    fun updateAnkiImageAnimated(value: Boolean) { ankiImageAnimated = value; prefs.putBoolean("anki_image_animated", value) }
    fun updateAnkiImageHeight(value: Int) { ankiImageHeight = value; prefs.putInt("anki_image_height", value) }

    fun updateThemeFamily(value: ThemeFamily) { themeFamily = value; prefs.put("theme_family", value.name) }
    fun updateThemeMode(value: ThemeMode) { themeMode = value; prefs.put("theme_mode", value.name) }
    fun updateAppIcon(value: AppIcon) { appIcon = value; prefs.put("app_icon", value.name) }
    fun updateSubtitleSize(value: Float) { subtitleSize = value; prefs.putFloat("subtitle_size", value) }
    fun updatePanelFraction(value: Float) { panelFraction = value; prefs.putFloat("panel_fraction", value) }
    fun updateAutoPause(value: Boolean) { autoPause = value; prefs.putBoolean("auto_pause", value) }
    fun updateFrequencyColours(value: Boolean) { frequencyColours = value; prefs.putBoolean("frequency_colours", value) }
    fun updateHighlightWithAnki(value: Boolean) { highlightWithAnki = value; prefs.putBoolean("underline_new_words", value) }
    fun updateShowComprehension(value: Boolean) { showComprehension = value; prefs.putBoolean("show_comprehension", value) }
    internal fun updateComprehensionTarget(value: Int) {
        require(value in comprehensionTargets)
        comprehensionTarget = value
        prefs.putInt("comprehension_target", value)
    }
    internal fun refreshDeckWords() { deckRefresh++ }
    fun updateMatureOnly(value: Boolean) { matureOnly = value; prefs.putBoolean("subtitle_mature_only", value) }
    internal fun updateThreshold(index: Int, rank: Int) {
        require(rank in FrequencyPalette.choices[index])
        frequencyPalette = frequencyPalette.copy(thresholds = frequencyPalette.thresholds.toMutableList().apply { set(index, rank) })
        prefs.putInt("frequency_limit_$index", rank)
    }

    internal fun updateWordColour(index: Int, rgb: Int?) {
        require(rgb == null || rgb in 0..0xFFFFFF)
        frequencyPalette = frequencyPalette.copy(overrides = frequencyPalette.overrides.toMutableList().apply { set(index, rgb) })
        if (rgb == null) prefs.remove("frequency_rgb_$index") else prefs.putInt("frequency_rgb_$index", rgb)
    }

    fun updateSimpleLookup(value: Boolean) { simpleLookup = value; prefs.putBoolean("simple_lookup", value) }
    fun updatePauseOnLookup(value: Boolean) { pauseOnLookup = value; prefs.putBoolean("pause_on_lookup", value) }
    fun updateCopyLines(value: Boolean) { copyLines = value; prefs.putBoolean("copy_lines", value) }
    fun updateScrollbars(value: Boolean) { scrollbars = value; prefs.putBoolean("show_scrollbars", value) }
    fun updateEpisodeNumbers(value: Boolean) { episodeNumbers = value; prefs.putBoolean("episode_numbers", value) }
    fun updateTidyNames(value: Boolean) { tidyNames = value; prefs.putBoolean("tidy_names", value) }
    fun updateContinueWatching(value: Boolean) { continueWatching = value; prefs.putBoolean("continue_watching", value) }
    fun updateLargePictures(value: Boolean) { largePictures = value; prefs.putBoolean("large_pictures", value) }
    fun updateShowProgress(value: Boolean) { showProgress = value; prefs.putBoolean("show_progress", value) }
    fun updateProgressChecks(value: Boolean) { progressChecks = value; prefs.putBoolean("progress_checks", value) }
    fun updateVideoProgress(value: Boolean) { videoProgress = value; prefs.putBoolean("video_progress", value) }
    fun updateFolderProgress(value: Boolean) { folderProgress = value; prefs.putBoolean("folder_progress", value) }
    fun updateBrowserExtension(value: Boolean) { browserExtension = value; prefs.putBoolean("browser_extension", value) }
    fun updateAutoUpdate(value: Boolean) { autoUpdate = value; prefs.putBoolean("auto_update", value) }
    fun updateUpdatesInHeader(value: Boolean) { updatesInHeader = value; prefs.putBoolean("updates_in_header", value) }

    /** How a file or folder called [name] is shown. */
    fun title(name: String): String = if (tidyNames) Titles.clean(name) else if (isVideoName(name)) name.substringBeforeLast('.') else name
    fun updatePanelHidden(value: Boolean) { panelHidden = value; prefs.putBoolean("panel_hidden", value) }
    fun updateVideoFill(value: Boolean) { videoFill = value; prefs.putBoolean("video_fill", value) }
    fun updateVolume(value: Int) { volume = value.coerceIn(0, 100); prefs.putInt("volume", volume) }
    fun updateMuted(value: Boolean) { muted = value; prefs.putBoolean("muted", value) }
    fun updateAnime4kPreset(value: Anime4K.Preset) { anime4kPreset = value; prefs.put("anime4k_preset", value.name) }
    fun updateAnime4kMode(value: Anime4K.Mode?) {
        anime4kMode = value
        if (value == null) prefs.remove("anime4k_advanced_mode") else prefs.put("anime4k_advanced_mode", value.name)
    }
    fun updateRoundedCorners(value: Boolean) { roundedCorners = value; prefs.putBoolean("rounded_corners", value) }
    fun updateTargetLanguage(code: String) { targetLanguage = code; prefs.put("target_language", code) }
    fun updatePeekLanguage(code: String?) { peekLanguage = code; prefs.put("peek_language", code ?: "") }
    fun updateLibraryRoot(value: String?) {
        libraryRoot = value
        if (value == null) prefs.remove("library_root") else prefs.put("library_root", value)
    }

    /** Stops listing the media folder. The files, and how far each was watched, are left as they are. */
    fun removeLibraryRoot() {
        // having had a folder is what says the welcome has run, for those who never finished it
        prefs.putBoolean("onboarded", onboarded)
        updateLibraryRoot(null)
    }

    /** Whether the welcome has run; anyone who'd picked a library before it existed has seen enough. */
    var onboarded by mutableStateOf(prefs.getBoolean("onboarded", libraryRoot != null))
        private set
    fun finishOnboarding() {
        onboarded = true
        prefs.putBoolean("onboarded", true)
        // someone new has nothing to catch up on
        updateNotesSeen(APP_VERSION)
    }

    /**
     * The latest version whose notes have been shown or read, so the first launch of each newer
     * one says what's new ([JustUpdated]) however it was installed. None before 1.4.0.
     */
    var notesSeen by mutableStateOf(prefs.get("notes_seen", null))
        private set
    fun updateNotesSeen(version: String) { notesSeen = version; prefs.put("notes_seen", version) }


    /** Whether the anonymous usage counts are sent (UsageStats); on unless turned off. */
    var usageStats by mutableStateOf(prefs.getBoolean("usage_stats", true))
        private set
    fun updateUsageStats(value: Boolean) { usageStats = value; prefs.putBoolean("usage_stats", value) }

    /** A random id for this install, made the first time it's asked for; all the counts know of anyone. */
    val installId: String by lazy {
        prefs.get("install_id", null) ?: java.util.UUID.randomUUID().toString().also { prefs.put("install_id", it) }
    }

    /**
     * The media servers signed in to (MediaServers), without their tokens, which are in
     * ServerSecrets.
     */
    override var serverAccounts by mutableStateOf(readServerAccounts())
        private set
    override fun updateServerAccounts(accounts: List<ServerAccount>) {
        prefs.put("server_accounts", JSONArray(accounts.map { it.toJson() }).toString())
        serverAccounts = accounts
    }

    private fun readServerAccounts(): List<ServerAccount> {
        val kept = runCatching { JSONArray(prefs.get("server_accounts", "[]")) }.getOrElse { JSONArray() }
        return (0 until kept.length()).mapNotNull { runCatching { ServerAccount.fromJson(kept.getJSONObject(it)) }.getOrNull() }
    }

    /** The subtitle sources added (SubtitleSources), without their tokens, which are in ServerSecrets. */
    override var subtitleSources by mutableStateOf(readSubtitleSources())
        private set
    override var lastSubtitleSourceId: String?
        get() = prefs.get("last_subtitle_source", null)
        set(value) {
            if (value == null) prefs.remove("last_subtitle_source") else prefs.put("last_subtitle_source", value)
        }

    override fun updateSubtitleSources(sources: List<SubtitleSource>) {
        prefs.put("subtitle_sources", JSONArray(sources.map { it.toJson() }).toString())
        subtitleSources = sources
    }

    private fun readSubtitleSources(): List<SubtitleSource> {
        val kept = runCatching { JSONArray(prefs.get("subtitle_sources", "[]")) }.getOrElse { JSONArray() }
        return (0 until kept.length()).mapNotNull { runCatching { SubtitleSource.fromJson(kept.getJSONObject(it)) }.getOrNull() }
    }

    // which show each source found a show's season as, keyed by a hash (Preferences keys are limited to 80 characters)
    private val sourceShows = prefs.node("source_shows")
    override fun rememberedShow(key: String): String? = sourceShows.get(key(key), null)
    override fun rememberShow(key: String, value: String) = sourceShows.put(key(key), value)

    /** What media servers know this install by; its own, so as not to share the usage counts' id. */
    override val serverDeviceId: String by lazy {
        prefs.get("server_device_id", null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.put("server_device_id", it) }
    }

    private var mixedServers by mutableStateOf(prefs.get("mixed_servers", "").split(',').filter { it.isNotEmpty() }.toSet())

    /** Whether an account's shows are mixed in with local ones; they're in a group of their own unless set to be. */
    override fun serverShowsMixed(accountId: String): Boolean = accountId in mixedServers
    override fun setServerShowsMixed(accountId: String, mixed: Boolean) {
        mixedServers = if (mixed) mixedServers + accountId else mixedServers - accountId
        prefs.put("mixed_servers", mixedServers.joinToString(","))
    }

    /** Whether the first-play tutorial has been through (PlayerTutorial); Settings › Keyboard brings it back. */
    var playerTutorialSeen by mutableStateOf(prefs.getBoolean("player_tutorial_seen", false))
        private set
    fun updatePlayerTutorialSeen(value: Boolean) { playerTutorialSeen = value; prefs.putBoolean("player_tutorial_seen", value) }

    /** The player's keys (Settings › Keyboard). Kept only once changed, so new defaults reach everyone else. */
    var keyMap by mutableStateOf(prefs.get("key_map", null)?.let { KeyMap.fromJson(it).map } ?: KeyMap.DEFAULT)
        private set
    fun updateKeyMap(value: KeyMap) {
        keyMap = value
        if (value.isDefault) prefs.remove("key_map") else prefs.put("key_map", value.toJson())
    }

    private fun readPalette() = FrequencyPalette(
        thresholds = FrequencyPalette.choices.mapIndexed { i, choices ->
            prefs.getInt("frequency_limit_$i", 0).takeIf { it in choices } ?: FrequencyPalette.defaults[i]
        },
        overrides = List(4) { prefs.getInt("frequency_rgb_$it", -1).takeIf { rgb -> rgb in 0..0xFFFFFF } },
    )

    private fun readDecks() = prefs.get("subtitle_decks", null)?.let { json ->
        runCatching {
            val names = JSONArray(json)
            (0 until names.length()).map { names.getString(it) }.toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * The settings the browser extension shares (BrowserHost.update), read again: the extension
     * writes them from the host's own process, so a running app has the old ones until this.
     */
    fun reloadShared() {
        runCatching { prefs.sync() }
        ThemeFamily.entries.firstOrNull { it.name == prefs.get("theme_family", null) }?.let { themeFamily = it }
        ThemeMode.entries.firstOrNull { it.name == prefs.get("theme_mode", null) }?.let { themeMode = it }
        subtitleSize = prefs.getFloat("subtitle_size", subtitleSize)
        autoPause = prefs.getBoolean("auto_pause", autoPause)
        pauseOnLookup = prefs.getBoolean("pause_on_lookup", pauseOnLookup)
        simpleLookup = prefs.getBoolean("simple_lookup", simpleLookup)
        frequencyColours = prefs.getBoolean("frequency_colours", true)
        highlightWithAnki = prefs.getBoolean("underline_new_words", true)
        matureOnly = prefs.getBoolean("subtitle_mature_only", true)
        frequencyPalette = readPalette()
        subtitleDecks = readDecks()
        copyLines = prefs.getBoolean("copy_lines", copyLines)
        scrollbars = prefs.getBoolean("show_scrollbars", scrollbars)
        peekLanguage = prefs.get("peek_language", "en").ifEmpty { null }
        keyMap = prefs.get("key_map", null)?.let { KeyMap.fromJson(it).map } ?: KeyMap.DEFAULT
    }

    /** Where the window was last left (WindowPlace); none before it's first opened. */
    fun windowPlace(): WindowPlace? = prefs.get("window_place", null)?.let(WindowPlace::decode)
    fun saveWindowPlace(place: WindowPlace) = prefs.put("window_place", place.encode())

    fun isBundledInstalled(name: String) = prefs.getBoolean("bundled:$name", false)
    fun setBundledInstalled(name: String) = prefs.putBoolean("bundled:$name", true)

    /**
     * The default dictionaries ([DictionaryCatalog.DEFAULTS]) come by themselves on a new install:
     * each wanted from the first launch until it's in, and after that left alone, so one removed
     * stays removed. Never wanted on an install from before it was a default, which has no value
     * for it here. (The frequency list keeps the key it had when it was the only one.)
     */
    fun defaultWanted(entry: DictionaryCatalog.Entry) = prefs.get(defaultKey(entry), null) == "wanted"
    fun wantDefault(entry: DictionaryCatalog.Entry) {
        if (prefs.get(defaultKey(entry), null) == null) prefs.put(defaultKey(entry), "wanted")
    }
    fun defaultLanded(entry: DictionaryCatalog.Entry) = prefs.put(defaultKey(entry), "done")
    private fun defaultKey(entry: DictionaryCatalog.Entry) =
        if (entry == DictionaryCatalog.JPDB) "frequency_list" else "default_dictionary:${entry.id}"

    // per video, keyed by a hash of the path (Preferences keys are limited to 80 characters)

    override fun position(path: String): Double = videos.getDouble("${key(path)}.pos", 0.0)
    override fun duration(path: String): Double = videos.getDouble("${key(path)}.dur", 0.0)

    fun savePosition(path: String, seconds: Double, duration: Double) {
        val k = key(path)
        if (duration > 0) videos.putDouble("$k.dur", duration)
        // finished episodes restart from the beginning, and count as watched from then on
        if (RecentVideos.finished(seconds, duration)) {
            videos.remove("$k.pos")
            videos.putBoolean("$k.watched", true)
        } else {
            videos.putDouble("$k.pos", seconds)
        }
        videos.remove("$k.hidden")
        markPlayed(path)
    }

    /** Whether [path] has been watched to the end (or marked so), for its folder's count. */
    fun watched(path: String): Boolean = videos.getBoolean("${key(path)}.watched", false)

    /** The videos played last, newest first, for Continue watching at the top of the library (RecentVideos). */
    override var recent by mutableStateOf(prefs.get("recent", "").split('\n').filter { it.isNotEmpty() })
        private set

    /** Counts progress changed from the library's menus, so its cards draw theirs again. */
    var progressChanges by mutableIntStateOf(0)
        private set

    /** Forgets where [path] was left and that it was watched: it plays from the start and leaves Continue watching. */
    fun clearProgress(path: String) {
        videos.remove("${key(path)}.pos")
        videos.remove("${key(path)}.watched")
        forgetRecent(path)
        progressChanges++
    }

    /** Counts [path] as watched, as if it had played to the end. */
    fun markWatched(path: String) {
        videos.remove("${key(path)}.pos")
        videos.putBoolean("${key(path)}.watched", true)
        forgetRecent(path)
        progressChanges++
    }

    /** Takes [path] out of Continue watching. Where it was left is kept, so it still picks up from there. */
    fun forgetRecent(path: String) {
        recent = recent - path
        prefs.put("recent", recent.joinToString("\n"))
    }

    /**
     * Keeps a media server's video out of Continue watching until it's played here again: the
     * server has a list of its own, which would otherwise put it straight back.
     */
    fun hideFromRow(key: String) {
        videos.putBoolean("${key(key)}.hidden", true)
        forgetRecent(key)
        progressChanges++
    }

    override fun hiddenFromRow(key: String): Boolean = videos.getBoolean("${key(key)}.hidden", false)

    /**
     * Where a media server's video starts, in seconds: the later of where it was left here and on
     * the server. The server's place is left aside once it says [played] and nothing is kept here.
     */
    fun startPosition(key: String, serverPosition: Double, played: Boolean): Double =
        app.mizune.servers.startPosition(position(key), serverPosition, played)

    /** How a video is named over the player and on a card: a server's by the server's own name for it. */
    fun title(video: Video): String = when (video) {
        is LocalVideo -> title(video.name)
        is ServerVideo -> video.item.name
    }

    private fun markPlayed(path: String) {
        var kept = RecentVideos.played(path, recent)
        while (kept.isNotEmpty() && kept.joinToString("\n").length > Preferences.MAX_VALUE_LENGTH) kept = kept.dropLast(1)
        recent = kept
        prefs.put("recent", kept.joinToString("\n"))
    }

    fun progress(path: String): Float {
        val duration = duration(path)
        return if (duration <= 0) 0f else (position(path) / duration).toFloat().coerceIn(0f, 1f)
    }

    fun subtitleOffset(path: String): Double = videos.getDouble("${key(path)}.offset", 0.0)
    fun setSubtitleOffset(path: String, seconds: Double) = videos.putDouble("${key(path)}.offset", seconds)

    /** Name of the track picked for a video; "" means "none" (translation only), null means not chosen. */
    fun trackChoice(path: String, role: String): String? = videos.get("${key(path)}.$role", null)
    fun setTrackChoice(path: String, role: String, name: String) = videos.put("${key(path)}.$role", name)
    fun clearTrackChoice(path: String, role: String) = videos.remove("${key(path)}.$role")


    private fun key(path: String): String =
        MessageDigest.getInstance("SHA-1").digest(path.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

/** Which app icon to show: the one matching the theme's light or dark side, or one of them always. */
enum class AppIcon(val label: String) { Theme("Match theme"), Light("Light"), Dark("Dark") }
