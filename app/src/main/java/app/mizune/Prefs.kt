package app.mizune

import app.mizune.ui.comprehensionTargets
import app.mizune.ui.FrequencyPalette
import android.content.Context
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import app.mizune.ui.InterfaceLanguage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.mizune.anki.AnkiException
import app.mizune.anki.CardFormat
import app.mizune.anki.CardFormats
import app.mizune.anki.CardTarget
import app.mizune.anki.MizuneNoteType
import app.mizune.library.RecentVideos
import app.mizune.servers.KeptProgress
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerStore
import app.mizune.subs.sources.SourceStore
import app.mizune.subs.sources.SubtitleSource
import org.json.JSONArray
import org.json.JSONObject

class Prefs(private val context: Context) : ServerStore, KeptProgress, SourceStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val positions = context.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val perVideo = context.getSharedPreferences("per_video", Context.MODE_PRIVATE)

    // --- Media servers; their tokens are apart, in ServerSecrets ---

    private val accounts = mutableStateOf(readServerAccounts())
    override val serverAccounts: List<ServerAccount> get() = accounts.value

    override fun updateServerAccounts(accounts: List<ServerAccount>) {
        prefs.edit { putString("server_accounts", JSONArray(accounts.map { it.toJson() }).toString()) }
        this.accounts.value = accounts
    }

    private val sources = mutableStateOf(readSubtitleSources())

    /** The subtitle sources added (SubtitleSources), without their tokens, which are with the servers'. */
    override val subtitleSources: List<SubtitleSource> get() = sources.value

    override var lastSubtitleSourceId: String?
        get() = prefs.getString("last_subtitle_source", null)
        set(value) = prefs.edit { putString("last_subtitle_source", value) }

    override fun updateSubtitleSources(sources: List<SubtitleSource>) {
        prefs.edit { putString("subtitle_sources", JSONArray(sources.map { it.toJson() }).toString()) }
        this.sources.value = sources
    }

    private fun readSubtitleSources(): List<SubtitleSource> {
        val kept = runCatching { JSONArray(prefs.getString("subtitle_sources", "[]")) }.getOrElse { JSONArray() }
        return (0 until kept.length()).mapNotNull { runCatching { SubtitleSource.fromJson(kept.getJSONObject(it)) }.getOrNull() }
    }

    override fun rememberedShow(key: String): String? = perVideo.getString("source_show:$key", null)

    override fun rememberShow(key: String, value: String) = perVideo.edit { putString("source_show:$key", value) }

    private fun readServerAccounts(): List<ServerAccount> {
        val kept = runCatching { JSONArray(prefs.getString("server_accounts", "[]")) }.getOrElse { JSONArray() }
        return (0 until kept.length()).mapNotNull { runCatching { ServerAccount.fromJson(kept.getJSONObject(it)) }.getOrNull() }
    }

    /** What media servers know this install by; its own, so as not to share the usage counts' id. */
    override val serverDeviceId: String by lazy {
        prefs.getString("server_device_id", null)
            ?: java.util.UUID.randomUUID().toString().also { id -> prefs.edit { putString("server_device_id", id) } }
    }

    private val mixedServers = mutableStateOf(prefs.getString("mixed_servers", "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet())

    /** Whether an account's shows are mixed in with local ones; they're in a group of their own unless set to be. */
    override fun serverShowsMixed(accountId: String): Boolean = accountId in mixedServers.value

    override fun setServerShowsMixed(accountId: String, mixed: Boolean) {
        mixedServers.value = if (mixed) mixedServers.value + accountId else mixedServers.value - accountId
        prefs.edit { putString("mixed_servers", mixedServers.value.joinToString(",")) }
    }

    /**
     * Takes a server's video out of Continue watching until it's played here again: its server has a
     * list of its own, which would otherwise put it straight back.
     */
    fun hideFromRow(key: String) {
        perVideo.edit { putBoolean("hidden:$key", true) }
        forgetRecent(key)
    }

    override fun hiddenFromRow(key: String): Boolean = perVideo.getBoolean("hidden:$key", false)

    var libraryTreeUri: String?
        get() = prefs.getString("library_tree_uri", null)
        set(value) = prefs.edit { putString("library_tree_uri", value) }

    /** Stops listing the media folder. The files, and how far each was watched, are left as they are. */
    fun removeLibraryRoot() {
        // having had a folder is what says the welcome has run, for those who never finished it
        onboarded = onboarded
        libraryTreeUri = null
        libraryPath = null
    }

    /** Whether the welcome has run; anyone who'd picked a library before it existed has seen enough. */
    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", libraryTreeUri != null)
        set(value) = prefs.edit { putBoolean("onboarded", value) }

    /** Whether the anonymous usage counts are sent (UsageStats); on unless turned off. */
    var usageStats: Boolean
        get() = prefs.getBoolean("usage_stats", true)
        set(value) = prefs.edit { putBoolean("usage_stats", value) }

    /** A random id for this install, made the first time it's asked for; all the counts know of anyone. */
    val installId: String
        get() = prefs.getString("install_id", null)
            ?: java.util.UUID.randomUUID().toString().also { id -> prefs.edit { putString("install_id", id) } }

    /** When the usage counts were last sent, so they go at most once a day. */
    var usageStatsSentAt: Long
        get() = prefs.getLong("usage_stats_sent_at", 0)
        set(value) = prefs.edit { putLong("usage_stats_sent_at", value) }

    /** Use the phone's shoulder triggers (via Shizuku) to step through lines. */
    var shoulderTriggers: Boolean
        get() = prefs.getBoolean("shoulder_triggers", true)
        set(value) = prefs.edit { putBoolean("shoulder_triggers", value) }

    private var appLanguage by mutableStateOf(InterfaceLanguage.preferred(listOfNotNull(prefs.getString("ui_language", null))))
    internal var deviceLanguage by mutableStateOf("en")
        private set

    init {
        // Carry an explicit choice across a phone upgrade once. After that, the system
        // setting wins, even if the user changes back to the device language.
        if (Build.VERSION.SDK_INT >= 33 && prefs.contains("ui_language")) {
            context.getSystemService(LocaleManager::class.java)?.let { manager ->
                if (manager.applicationLocales.isEmpty) {
                    appLanguage?.let { manager.applicationLocales = LocaleList.forLanguageTags(InterfaceLanguage.tag(it)) }
                }
                prefs.edit { remove("ui_language") }
            }
        }
        refreshLanguages()
    }

    // Android 13 shares this selection with Settings on the phone.
    var uiLanguage: String?
        get() = appLanguage
        set(code) {
            require(code == null || code in InterfaceLanguage.options)
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                    if (code == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(InterfaceLanguage.tag(code))
            } else {
                prefs.edit { putString("ui_language", code) }
            }
            appLanguage = code
            InterfaceLanguage.current = displayLanguage
        }

    /** System locales exclude the app's override and retain the user's order of preference. */
    fun refreshLanguages() {
        val manager = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java) else null
        val systemLocales = if (Build.VERSION.SDK_INT >= 33 && manager != null) manager.systemLocales
            else android.content.res.Resources.getSystem().configuration.locales
        deviceLanguage = InterfaceLanguage.resolve(null, systemLocales.tags())
        if (Build.VERSION.SDK_INT >= 33 && manager != null) {
            appLanguage = InterfaceLanguage.preferred(manager.applicationLocales.tags())
        }
    }

    private fun LocaleList.tags() = (0 until size()).map { get(it).toLanguageTag() }

    val displayLanguage get() = uiLanguage ?: deviceLanguage
    val peekLanguageChosen get() = prefs.contains("peek_language")

    private var target by mutableStateOf(prefs.getString("target_language", "ja") ?: "ja")

    /** The language you are studying: the line track is chosen in it. */
    var targetLanguage: String
        get() = target
        set(value) {
            target = value
            prefs.edit { putString("target_language", value) }
        }

    private val peek = mutableStateOf(prefs.getString("peek_language", "en")?.takeIf { it.isNotEmpty() })

    /** The language a hold on the line reveals, or null for none. */
    var peekLanguage: String?
        get() = peek.value
        set(value) {
            peek.value = value
            prefs.edit { putString("peek_language", value ?: "") }
        }

    /** The single theme chosen before themes came in families, or "system"; read once to carry it over. */
    val theme: String?
        get() = prefs.getString("theme", null)

    var themeFamily: String?
        get() = prefs.getString("theme_family", null)
        set(value) = prefs.edit { putString("theme_family", value) }

    var themeMode: String?
        get() = prefs.getString("theme_mode", null)
        set(value) = prefs.edit { putString("theme_mode", value) }

    /** Show the video and panel as rounded cards. */
    var roundedCorners: Boolean
        get() = prefs.getBoolean("rounded_corners", false)
        set(value) = prefs.edit { putBoolean("rounded_corners", value) }

    /** Folder names from the library root to the last opened folder, joined by "/". */
    var libraryPath: String?
        get() = prefs.getString("library_path", null)
        set(value) = prefs.edit { putString("library_path", value) }

    /** Each video's place in its folder, on its card in the library. */
    var episodeNumbers: Boolean
        get() = prefs.getBoolean("episode_numbers", true)
        set(value) = prefs.edit { putBoolean("episode_numbers", value) }

    /** Show and folder names without release tags, and episodes as "Episode 1" (see Titles). */
    var tidyNames: Boolean
        get() = prefs.getBoolean("tidy_names", true)
        set(value) = prefs.edit { putBoolean("tidy_names", value) }

    /** Continue watching at the top of the library. */
    var continueWatching: Boolean
        get() = prefs.getBoolean("continue_watching", true)
        set(value) = prefs.edit { putBoolean("continue_watching", value) }

    /** How far through each video and folder the library shows: how many are watched, and, each on its own, ticks, videos' lines and folders' slices. */
    var showProgress: Boolean
        get() = prefs.getBoolean("show_progress", true)
        set(value) = prefs.edit { putBoolean("show_progress", value) }

    var progressChecks: Boolean
        get() = prefs.getBoolean("progress_checks", true)
        set(value) = prefs.edit { putBoolean("progress_checks", value) }

    var videoProgress: Boolean
        get() = prefs.getBoolean("video_progress", true)
        set(value) = prefs.edit { putBoolean("video_progress", value) }

    var folderProgress: Boolean
        get() = prefs.getBoolean("folder_progress", false)
        set(value) = prefs.edit { putBoolean("folder_progress", value) }

    /** The desired comprehension for the library's episode suggestion. */
    var comprehensionTarget: Int
        get() = prefs.getInt("comprehension_target", 90).takeIf { it in comprehensionTargets } ?: 90
        set(value) = prefs.edit { putInt("comprehension_target", value) }

    var showComprehension: Boolean
        get() = prefs.getBoolean("show_comprehension", false)
        set(value) = prefs.edit { putBoolean("show_comprehension", value) }

    internal val wordMappingKey: String get() = prefs.getString("anki_formats", "{}").orEmpty()

    internal fun cachedComprehensionWords(key: String): Set<String>? =
        prefs.getStringSet("comprehension_known_words", null)
            ?.takeIf { prefs.getString("comprehension_deck_key", null) == key }

    internal fun cacheComprehensionWords(key: String, words: Set<String>) = prefs.edit {
        putString("comprehension_deck_key", key)
        putStringSet("comprehension_known_words", words)
    }

    /** New versions download by themselves; off, they wait to be asked for (AppUpdater). */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(value) = prefs.edit { putBoolean("auto_update", value) }

    /** A new version is shown in the library's header, not only in Settings. */
    var updatesInHeader: Boolean
        get() = prefs.getBoolean("updates_in_header", true)
        set(value) = prefs.edit { putBoolean("updates_in_header", value) }

    var frequencyColours: Boolean
        get() = prefs.getBoolean("frequency_colours", true)
        set(value) = prefs.edit { putBoolean("frequency_colours", value) }

    internal var frequencyPalette: FrequencyPalette
        get() = FrequencyPalette(
            FrequencyPalette.choices.mapIndexed { i, choices ->
                prefs.getInt("frequency_limit_$i", 0).takeIf { it in choices } ?: FrequencyPalette.defaults[i]
            },
            List(4) { prefs.getInt("frequency_rgb_$it", -1).takeIf { rgb -> rgb in 0..0xFFFFFF } },
        )
        set(value) = prefs.edit {
            value.thresholds.forEachIndexed { i, rank -> putInt("frequency_limit_$i", rank) }
            value.overrides.forEachIndexed { i, rgb -> putInt("frequency_rgb_$i", rgb ?: -1) }
        }

    var highlightWithAnki: Boolean
        get() = prefs.getBoolean("highlight_anki", true)
        set(value) = prefs.edit { putBoolean("highlight_anki", value) }

    var matureOnly: Boolean
        get() = prefs.getBoolean("mature_only", true)
        set(value) = prefs.edit { putBoolean("mature_only", value) }

    /** Null follows the destination when it changes. */
    var checkedDecks: Set<String>?
        get() = prefs.getStringSet("checked_decks", null)
        set(value) = prefs.edit { putStringSet("checked_decks", value) }

    var simpleLookup: Boolean
        get() = prefs.getBoolean("simple_lookup", true)
        set(value) = prefs.edit { putBoolean("simple_lookup", value) }

    var simplePopupLookup: Boolean
        get() = prefs.getBoolean("simple_popup_lookup", true)
        set(value) = prefs.edit { putBoolean("simple_popup_lookup", value) }

    /** The study panel dragged off screen: the video takes it all, for just watching. */
    var panelHidden: Boolean
        get() = prefs.getBoolean("panel_hidden", false)
        set(value) = prefs.edit { putBoolean("panel_hidden", value) }

    /** Pause when the current line ends (mpvacious "play up to next"). */
    var autoPause: Boolean
        get() = prefs.getBoolean("auto_pause", false)
        set(value) = prefs.edit { putBoolean("auto_pause", value) }

    /** Copy each new line to the clipboard, for use with an external dictionary. */
    var copyLines: Boolean
        get() = prefs.getBoolean("copy_lines", false)
        set(value) = prefs.edit { putBoolean("copy_lines", value) }

    var pauseOnLookup: Boolean
        get() = prefs.getBoolean("pause_on_lookup", true)
        set(value) = prefs.edit { putBoolean("pause_on_lookup", value) }

    /** Zoom the video to fill its area (mpv panscan) instead of fitting it. */
    var videoFill: Boolean
        get() = prefs.getBoolean("video_fill", false)
        set(value) = prefs.edit { putBoolean("video_fill", value) }

    /** Keep the player in landscape (either way up) instead of turning with the phone. */
    var landscapeLock: Boolean
        get() = prefs.getBoolean("landscape_lock", false)
        set(value) = prefs.edit { putBoolean("landscape_lock", value) }

    /** Whether the first-run gesture guide has been dismissed. */
    var gestureGuideSeen: Boolean
        get() = prefs.getBoolean("gesture_guide_seen", false)
        set(value) = prefs.edit { putBoolean("gesture_guide_seen", value) }

    /** Share of the screen height used by the video in portrait. */
    var portraitVideoFraction: Float
        get() = prefs.getFloat("portrait_video_fraction", 0.34f)
        set(value) = prefs.edit { putFloat("portrait_video_fraction", value) }

    /** Share of the screen width used by the study panel in landscape. */
    var panelFraction: Float
        get() = prefs.getFloat("panel_fraction", 0.37f)
        set(value) = prefs.edit { putFloat("panel_fraction", value) }

    var subtitleSize: Float
        get() = prefs.getFloat("subtitle_size", 26f)
        set(value) = prefs.edit { putFloat("subtitle_size", value) }

    // --- Anki cards, through AnkiDroid ---

    private val cards = mutableStateOf(prefs.getBoolean("anki_enabled", true))
    var ankiEnabled: Boolean
        get() = cards.value
        set(value) {
            cards.value = value
            prefs.edit { putBoolean("anki_enabled", value) }
        }

    /** Mizune's own deck and note type (made in AnkiDroid when first needed) until others are chosen. */
    var ankiDeck: String
        get() = prefs.getString("anki_deck", null) ?: MizuneNoteType.DECK
        set(value) = prefs.edit { putString("anki_deck", value) }

    var ankiNoteType: String
        get() = prefs.getString("anki_note_type", null) ?: MizuneNoteType.NAME
        set(value) = prefs.edit { putString("anki_note_type", value) }

    /** Tags for new cards, separated by spaces. */
    var ankiTags: String
        get() = prefs.getString("anki_tags", "mizune") ?: ""
        set(value) = prefs.edit { putString("anki_tags", value) }

    /** Seconds of audio kept before and after the line. */
    var ankiAudioPadding: Float
        get() = prefs.getFloat("anki_audio_padding", 0.3f)
        set(value) = prefs.edit { putFloat("anki_audio_padding", value) }

    /** The screenshot moves: the whole line, animated, instead of the frame on screen. */
    var ankiImageAnimated: Boolean
        get() = prefs.getBoolean("anki_image_animated", true)
        set(value) = prefs.edit { putBoolean("anki_image_animated", value) }

    /** Height of the screenshot in pixels. */
    var ankiImageHeight: Int
        get() = prefs.getInt("anki_image_height", 360)
        set(value) = prefs.edit { putInt("anki_image_height", value) }

    /** How each note type's fields are filled, by note type. */
    private var ankiFormats: JSONObject
        get() = runCatching { JSONObject(prefs.getString("anki_formats", "{}")!!) }.getOrElse { JSONObject() }
        set(value) = prefs.edit { putString("anki_formats", value.toString()) }

    /** [noteType]'s fields as saved; Mizune's own as they come until changed. */
    fun cardFormat(noteType: String): CardFormat? =
        ankiFormats.optJSONObject(noteType)?.let { CardFormats.upgrade(CardFormat.fromJson(noteType, it.toString())) }
            ?: MizuneNoteType.FORMAT.takeIf { noteType == MizuneNoteType.NAME }

    fun saveCardFormat(format: CardFormat) {
        ankiFormats = ankiFormats.put(format.noteType, JSONObject(format.toJson()))
    }

    /** Gives [noteType] a source for each of [fieldNames]: as saved where it still fits, otherwise suggested. */
    fun fillCardFormat(noteType: String, fieldNames: List<String>): CardFormat {
        val saved = cardFormat(noteType)
        val filled = CardFormats.fill(saved, noteType, fieldNames)
        if (filled.fields != saved?.fields) saveCardFormat(filled)
        return filled
    }

    /** Where new cards go, or an [AnkiException] saying what still has to be chosen. */
    fun cardTarget(): CardTarget {
        val format = cardFormat(ankiNoteType) ?: throw AnkiException("Set up the fields of $ankiNoteType in settings, under Anki")
        return CardTarget(format, ankiDeck, ankiTags.split(' ', '\u3000').filter { it.isNotBlank() })
    }

    /** Position a library thumbnail, kept under [key] in the thumbnail store, was taken at, to know when to refresh it. */
    fun thumbnailPosition(key: String): Double = perVideo.getFloat("thumbpos:$key", -1f).toDouble()

    fun setThumbnailPosition(key: String, seconds: Double) =
        perVideo.edit { putFloat("thumbpos:$key", seconds.toFloat()) }

    /** Seconds to shift a video's subtitles (positive = subtitles appear later). */
    fun subtitleOffset(uri: String): Double = perVideo.getFloat("offset:$uri", 0f).toDouble()

    fun setSubtitleOffset(uri: String, seconds: Double) =
        perVideo.edit { putFloat("offset:$uri", seconds.toFloat()) }

    /** Name of the track picked for a video; "" means "none" (translation only), null means not chosen. */
    fun trackChoice(uri: String, role: String): String? = perVideo.getString("$role:$uri", null)

    fun setTrackChoice(uri: String, role: String, name: String) =
        perVideo.edit { putString("$role:$uri", name) }

    fun clearTrackChoice(uri: String, role: String) = perVideo.edit { remove("$role:$uri") }

    override fun position(path: String): Double = positions.getFloat(path, 0f).toDouble()

    /** Length of a video, once it has been opened at least once (0 if unknown). */
    override fun duration(path: String): Double = perVideo.getFloat("duration:$path", 0f).toDouble()

    fun savePosition(uri: String, seconds: Double, duration: Double) {
        if (duration > 0) perVideo.edit { putFloat("duration:$uri", duration.toFloat()) }
        positions.edit {
            // finished episodes restart from the beginning, and count as watched from then on
            if (RecentVideos.finished(seconds, duration)) remove(uri) else putFloat(uri, seconds.toFloat())
        }
        if (RecentVideos.finished(seconds, duration)) perVideo.edit { putBoolean("watched:$uri", true) }
        perVideo.edit { remove("hidden:$uri") }
        markPlayed(uri)
    }

    /** Whether [uri] has been watched to the end (or marked so), for its folder's count. */
    fun watched(uri: String): Boolean = perVideo.getBoolean("watched:$uri", false)

    /** Counts [uri] as watched, as if it had played to the end. */
    fun markWatched(uri: String) {
        positions.edit { remove(uri) }
        perVideo.edit { putBoolean("watched:$uri", true) }
        forgetRecent(uri)
    }

    /** The videos played last, newest first, for Continue watching at the top of the library (RecentVideos). */
    override val recent: List<String>
        get() = prefs.getString("recent", "").orEmpty().split('\n').filter { it.isNotEmpty() }

    /** Forgets where [uri] was left and that it was watched: it plays from the start and leaves Continue watching. */
    fun clearProgress(uri: String) {
        positions.edit { remove(uri) }
        perVideo.edit { remove("watched:$uri") }
        forgetRecent(uri)
    }

    /** Takes [uri] out of Continue watching. Where it was left is kept, so it still picks up from there. */
    fun forgetRecent(uri: String) = prefs.edit { putString("recent", (recent - uri).joinToString("\n")) }

    private fun markPlayed(uri: String) {
        val recent = recent
        // a position is saved at every pause; the list only changes when the video does
        if (recent.firstOrNull() == uri) return
        prefs.edit { putString("recent", RecentVideos.played(uri, recent).joinToString("\n")) }
    }

    fun progress(uri: String, duration: Double): Float =
        if (duration <= 0) 0f else (position(uri) / duration).toFloat().coerceIn(0f, 1f)
}
