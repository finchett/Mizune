package app.mizune.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mizune.servers.ServerSecrets
import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.LanguageDetector
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sources.SourceClient
import app.mizune.subs.sources.SourceKind
import app.mizune.subs.sources.SourceLookup
import app.mizune.subs.sources.SourceStore
import app.mizune.subs.sources.SubtitleSource
import app.mizune.subs.sources.VideoQuery
import app.mizune.subs.sync.SubtitleSync
import app.mizune.subs.sync.SyncReference
import app.mizune.subs.sync.TrackTimings
import java.io.IOException
import java.util.UUID

internal fun sourceProblem(error: Throwable, source: String): String =
    tr(SourceClient.explain(error, "{0}"), source)

/**
 * The subtitle sources the user added, each with their own token (kept in [secrets]), and the
 * files chosen for each video ([chosen]). Calls that go over the network or the disk block, so keep
 * them off the UI thread; the rest is Compose state for the UI to read.
 */
class SubtitleSources(
    private val store: SourceStore,
    private val secrets: ServerSecrets,
    val chosen: ChosenSubtitles,
    /** How each video's tracks were lined up with it, chosen files and the video's own alike. */
    val timings: TrackTimings,
    private val userAgent: String,
    /** The target and peek language. */
    private val languages: () -> List<String>,
    val logError: (String, Throwable) -> Unit = { _, _ -> },
) {
    var sources by mutableStateOf(store.subtitleSources)
        private set

    fun pickerSource(): SubtitleSource? {
        val last = store.lastSubtitleSourceId
        return sources.firstOrNull { it.id == last } ?: sources.firstOrNull()
    }

    fun rememberPickerSource(source: SubtitleSource) {
        store.lastSubtitleSourceId = source.id
    }

    /** Whether tokens are in a file for want of a keyring (Linux), as of the last call here. */
    var keptInFile by mutableStateOf(false)
        private set

    /** What the last check of each source found wrong, by its id; none for a source that's fine or not checked. */
    private val problems = mutableStateMapOf<String, String>()

    fun problem(source: SubtitleSource): String? = problems[source.id]

    /** A source with [token], made but not kept, to check before [add]. */
    fun client(name: String, address: String, token: String, kind: SourceKind, downloadAddress: String?, tags: List<String> = emptyList()): SourceClient =
        SourceClient(
            SubtitleSource(UUID.randomUUID().toString(), name.trim().ifEmpty { SubtitleSource.nameFor(address) }, address.trim(), kind, downloadAddress, tags),
            token.trim(),
            userAgent,
        )

    /** Keeps [client]'s source and its token. Throws [IOException] when the token can't be kept. */
    fun add(client: SourceClient, token: String): SubtitleSource {
        val source = client.source
        secrets.write(source.secretId, token.trim())
        store.updateSubtitleSources(store.subtitleSources + source)
        sources = store.subtitleSources
        keptInFile = secrets.keptInFile
        problems.remove(source.id)
        return source
    }

    fun updateTags(source: SubtitleSource, tags: List<String>) {
        store.updateSubtitleSources(store.subtitleSources.map { if (it.id == source.id) it.copy(tags = tags) else it })
        sources = store.subtitleSources
    }

    /** Takes [source] away, with its token. */
    fun remove(source: SubtitleSource) {
        runCatching { secrets.delete(source.secretId) }.onFailure { logError("delete subtitle source token", it) }
        store.updateSubtitleSources(store.subtitleSources.filter { it.id != source.id })
        if (store.lastSubtitleSourceId == source.id) store.lastSubtitleSourceId = null
        sources = store.subtitleSources
        problems.remove(source.id)
    }

    /** [source]'s lookup, or null when its token can't be read. */
    fun lookup(source: SubtitleSource): SourceLookup? {
        val token = secrets.read(source.secretId) ?: return null
        return SourceLookup(SourceClient(source, token, userAgent), store, languages)
    }

    /** Asks every source whether it still answers with its token. */
    fun check() {
        keptInFile = secrets.keptInFile
        for (source in sources) {
            val lookup = lookup(source)
            if (lookup == null) {
                problems[source.id] = tr("Mizune can't read the token. Remove the source and add it again.")
                continue
            }
            runCatching { lookup.client.check() }
                .onSuccess { problems.remove(source.id) }
                .onFailure { problems[source.id] = sourceProblem(it, source.name) }
        }
    }

    /** Keeps [bytes] as the file [name] chosen for the video, and returns it as a track, as it came, or null when there's nothing in it to show. */
    fun choose(videoKey: String, name: String, bytes: ByteArray, fallbackLanguage: String? = null, fileLanguage: String? = null): SubtitleTrack? {
        val hints = languages()
        val track = ChosenSubtitles.read(name, bytes, hints) ?: return null
        val tag = fileLanguage ?: SubtitleFiles.codeForTag(track.language)?.takeIf { SubtitleFiles.language(it) != null }
        // The user chooses the slot. A language label helps identify the file, never rules it out.
        val language = if (fallbackLanguage == null) null else LanguageDetector.effectiveLanguage(track, tag)
            ?: LanguageDetector.detect(track.cues.take(3).joinToString(" ") { it.text }) ?: fallbackLanguage
        val filename = if (language != null && SubtitleFiles.codeForTag(SubtitleFiles.sidecarLanguageTag(name)) != language) {
            "${name.substringBeforeLast('.')}.$language.${name.substringAfterLast('.')}"
        } else name
        separateChosenTimings(videoKey)
        val kept = chosen.add(videoKey, filename, bytes, hints).name
        // how a file of this name was lined up before isn't how this one is
        timings.clear(videoKey, SubtitleTrack.chosenKey(kept))
        return track.copy(name = kept, language = language ?: SubtitleFiles.sidecarLanguageTag(kept))
    }

    /** Local translations follow the study track just like files picked from a source. */
    fun lineUpChosen(player: TimedPlayer, track: SubtitleTrack, reference: () -> SyncReference.Timing?) {
        val study = player.primary.value
        val (target, peek) = languages().let { it.firstOrNull() to it.getOrNull(1) }
        val translation = peek != null && peek != target && SubtitleFiles.isLanguage(track, peek)
        lineUp(player.timingKey, track) {
            if (translation && study != null && study.cues.isNotEmpty()) studyReference(study) else reference()
        }
    }

    /** Takes away the file [name] chosen for the video, with how it was lined up. */
    fun unchoose(videoKey: String, name: String) {
        chosen.remove(videoKey, name)
        timings.clear(videoKey, SubtitleTrack.chosenKey(name))
    }

    private val working = mutableStateMapOf<String, Any>()
    private val lineUpLock = Any()

    /** Whether the video's track [track] is being lined up now. */
    fun liningUp(videoKey: String, track: String): Boolean = working.containsKey("$videoKey|$track")

    /**
     * Lines [track] (as it came, not as it was lined up before) up with [reference], the video's
     * timing (see SubtitleSync), and keeps how. Null when the video's timing couldn't be had.
     * Listening to a video's sound for the first time takes a while: call it off the UI thread.
     */
    fun lineUp(videoKey: String, track: SubtitleTrack, reference: () -> SyncReference.Timing?): TrackTimings.Timing? {
        val key = "$videoKey|${track.key}"
        val attempt = Any()
        synchronized(lineUpLock) {
            if (working.containsKey(key)) return null
            working[key] = attempt
        }
        try {
            val timing = runCatching(reference).onFailure { logError("subtitle timing", it) }.getOrNull() ?: return null
            synchronized(lineUpLock) { if (working[key] !== attempt) return null }
            return runCatching {
                val study = timing.studyCues
                val alignment = if (study != null) SubtitleSync.alignTracks(study, track.cues, timing.signal)
                    else SubtitleSync.align(timing.signal, track.cues)
                val sync = alignment?.copy(against = timing.against)
                synchronized(lineUpLock) {
                    if (working[key] !== attempt) return null
                    timings.set(videoKey, track.key, sync)
                    timings.get(videoKey, track.key).also { working.remove(key) }
                }
            }.onFailure { logError("subtitle line-up", it) }.getOrNull()
        } finally {
            synchronized(lineUpLock) {
                if (working[key] === attempt) working.remove(key)
            }
        }
    }

    /** Stops lining up the video's track [track]: it stays as it was. */
    fun stop(videoKey: String, track: String): Boolean {
        val key = "$videoKey|$track"
        return synchronized(lineUpLock) { working.remove(key) != null }
    }

    /** Something that lined itself up, said for a few seconds with a way to undo it. */
    class Announcement(
        val text: String,
        val track: String,
        val canUndo: Boolean = false,
        val at: Long = System.currentTimeMillis(),
    )

    private val announcements = mutableStateMapOf<String, Announcement>()
    private val fresh = mutableStateMapOf<String, Boolean>()

    fun announcement(videoKey: String): Announcement? = announcements[videoKey]

    fun dismiss(videoKey: String) {
        announcements.remove(videoKey)
    }

    /** Whether a track of the video lined itself up since its timing was last looked at. */
    fun fresh(videoKey: String): Boolean = fresh[videoKey] == true

    fun seen(videoKey: String) {
        fresh.remove(videoKey)
    }

    private fun announce(videoKey: String, track: String, result: SubtitleSync.Result?) {
        result ?: return
        val text = if (result.unmoved) tr("Subtitles already in time") else tr("Lined up, {0}", result.describe { tr(it) })
        announcements[videoKey] = Announcement(text, track, canUndo = !result.unmoved)
        fresh[videoKey] = true
    }

    /** Puts the video's track [track] back as it came. */
    fun undoLineUp(videoKey: String, track: String) = timings.clear(videoKey, track)

    // A failed timing update must not prevent a subtitle file from loading.
    private fun separateChosenTimings(videoKey: String) {
        runCatching { timings.separateChosen(videoKey, chosen) }.onFailure { logError("subtitle timing", it) }
    }

    /** The files chosen for the video, as tracks. */
    fun tracks(videoKey: String): List<SubtitleTrack> = chosen.tracks(videoKey, languages()).also {
        if (it.isNotEmpty()) separateChosenTimings(videoKey)
    }

    /** What [find] tells as it goes and when it's done. */
    sealed interface Finding {
        data class Looking(val source: SubtitleSource) : Finding
        /** Working out the video's timing, to line its files up with: listening to its sound can take a while. */
        data class LiningUp(val source: SubtitleSource) : Finding
        /** [track] as it came; how it was lined up is in [timings]. */
        data class Found(val source: SubtitleSource, val track: SubtitleTrack) : Finding
        /** Nothing found; [note] says why, when it's worth saying. */
        data class Nothing(val note: String?) : Finding
    }

    /**
     * Looks through the sources for [query]'s subtitles, once a video: what's found is kept as a
     * file chosen for [videoKey]. A source that couldn't be reached leaves it to be looked for
     * again next time. [tell] hears how it goes.
     */
    fun find(videoKey: String, query: VideoQuery, reference: () -> SyncReference.Timing?, tell: (Finding) -> Unit) {
        if (sources.isEmpty() || chosen.looked(videoKey)) return
        var settled = true
        var note: String? = null
        // the video's timing is worked out once, if a source has files to line up
        var timing: SyncReference.Timing? = null
        var timed = false
        for (source in sources) {
            val lookup = lookup(source) ?: continue
            tell(Finding.Looking(source))
            try {
                val found = lookup.find(query) {
                    if (!timed) {
                        tell(Finding.LiningUp(source))
                        timing = runCatching(reference).onFailure { logError("subtitle timing", it) }.getOrNull()
                        timed = true
                    }
                    timing?.signal
                }
                val kept = choose(videoKey, found.name, found.bytes) ?: throw SourceLookup.NothingThere("Mizune couldn't read {0}.", found.name)
                timings.set(videoKey, kept.key, found.sync?.copy(against = timing?.against.orEmpty()))
                announce(videoKey, kept.key, found.sync)
                chosen.markLooked(videoKey)
                tell(Finding.Found(source, kept))
                return
            } catch (e: SourceLookup.NothingThere) {
                if (note == null) note = tr(e.reason, *e.details)
            } catch (e: Exception) {
                settled = false
                if (note == null) note = sourceProblem(e, source.name)
                logError("subtitle source ${source.name}", e)
            }
        }
        if (settled) chosen.markLooked(videoKey)
        tell(Finding.Nothing(note))
    }
}
