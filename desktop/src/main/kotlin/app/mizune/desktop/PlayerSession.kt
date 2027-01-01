package app.mizune.desktop

import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.library.RecentVideos
import app.mizune.library.Sitting
import app.mizune.media.AudioTrack
import app.mizune.servers.Opening
import app.mizune.servers.ServerStream
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sync.TrackTimings
import app.mizune.ui.TimedPlayer
import app.mizune.ui.ProgressReports
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * Playback state and line-by-line navigation for one video. Mirrors the Android PlayerSession.
 * A video on a media server comes with its [stream] (see [DesktopApp.session]).
 */
class PlayerSession internal constructor(
    private val settings: Settings,
    val player: MpvPlayer,
    val video: Video,
    private val stream: ServerStream? = null,
    /** How this video's tracks were lined up with it; null for none. */
    private val timings: TrackTimings? = null,
) : TimedPlayer {
    private val path = video.key
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sitting = Sitting()
    /** Pictures of the video for over the seek bar. */
    val previews = when (video) {
        is LocalVideo -> SeekPreviews(video)
        is ServerVideo -> SeekPreviews(checkNotNull(stream).previewSource())
    }

    private val _opening = MutableStateFlow<Opening>(Opening.Waiting)
    val opening: StateFlow<Opening> = _opening.asStateFlow()
    /** Held while loading and closing, so nothing is loaded once it's closed. */
    private val loading = Any()
    @Volatile private var closed = false
    /** What the media server is told while its video plays. */
    private val reports = stream?.let(::ProgressReports)

    override val position: StateFlow<Double> get() = player.position
    val duration: StateFlow<Double> get() = player.duration
    val paused: StateFlow<Boolean> get() = player.paused
    /** Whether the video has played to its end. */
    val ended: StateFlow<Boolean> get() = player.ended

    private val _primary = MutableStateFlow<SubtitleTrack?>(null)
    override val primary: StateFlow<SubtitleTrack?> = _primary.asStateFlow()

    private val translationLock = Any()
    // A saved translation can be temporarily unavailable. Keep the choice for when it returns.
    @Volatile private var automaticTranslation = settings.trackChoice(path, "secondary") == null
    private val _secondary = MutableStateFlow<SubtitleTrack?>(null)
    override val secondary: StateFlow<SubtitleTrack?> = _secondary.asStateFlow()

    val audioTracks: StateFlow<List<AudioTrack>> get() = player.audioTracks
    val audioTrack: StateFlow<Int?> get() = player.audioTrack

    private val _linesRead = MutableStateFlow(0)
    /** Goes up as lines of picture tracks are read, so what shows their text can redraw. */
    val linesRead: StateFlow<Int> = _linesRead.asStateFlow()

    private val _tracks = MutableStateFlow<List<SubtitleTrack>>(emptyList())
    val tracks: StateFlow<List<SubtitleTrack>> = _tracks.asStateFlow()

    private val _chosen = MutableStateFlow<List<String>>(emptyList())
    /** The names of the tracks read from files chosen for this video, in the order chosen. */
    val chosen: StateFlow<List<String>> = _chosen.asStateFlow()

    /** Subtitle shift in seconds; positive means subtitles appear later. */
    private val _offset = MutableStateFlow(settings.subtitleOffset(path))
    override val offset: StateFlow<Double> = _offset.asStateFlow()

    /** Cue on screen now, or the last one that started (-1 before the first line). */
    private val _lineIndex = MutableStateFlow(-1)
    val lineIndex: StateFlow<Int> = _lineIndex.asStateFlow()

    /** Whether [lineIndex] is actually being spoken/shown right now. */
    private val _lineActive = MutableStateFlow(false)
    val lineActive: StateFlow<Boolean> = _lineActive.asStateFlow()

    private var autoPausedLine = -1
    /** A line to stop at the end of once, whatever the stop-at-end setting says (-1 for none). */
    private var stopAfterLine = -1
        set(value) { field = value; _stopsOnce.value = value >= 0 }
    /**
     * Whether the stop-at-end setting is held off. The plain keys (h/l, and carrying on from a
     * pause) mean "don't stop", so playback runs on until a key that stops at the end (j/k/;)
     * or the setting itself asks for stops again.
     */
    private var keepPlaying = false
        set(value) { field = value; _stopsHeld.value = value }

    private val _stopsOnce = MutableStateFlow(false)
    /** Whether playback stops at the end of the line ahead, setting or not (j/k/;). */
    val stopsOnce: StateFlow<Boolean> = _stopsOnce.asStateFlow()

    private val _stopsHeld = MutableStateFlow(false)
    /** Whether the stop-at-end setting is held off for now, by a key that plays on ([keepPlaying]). */
    val stopsHeld: StateFlow<Boolean> = _stopsHeld.asStateFlow()

    private val _stoppedAtLine = MutableStateFlow(false)
    /** Paused by a line ending rather than by the user, so the controls can stay out of the way. */
    val stoppedAtLine: StateFlow<Boolean> = _stoppedAtLine.asStateFlow()
    private var lastCopiedLine = -1
    /**
     * Whether [start] has been called. Before it the position is the one about to be played from,
     * or not yet known, so it's not saved over the one already saved.
     */
    @Volatile private var started = false

    init {
        player.property("alang", SubtitleFiles.mpvLanguages(settings.targetLanguage))
        // the player is shared, so a track picked in the last video mustn't carry over
        player.property("aid", "auto")
        when (video) {
            is LocalVideo -> {
                load(video.file.absolutePath, settings.position(path))
                _opening.value = Opening.Ready(video.file.absolutePath)
            }
            is ServerVideo -> {
                // nothing of the last video stays up while the server is asked
                player.unload()
                player.setPaused(true)
                scope.launch(Dispatchers.IO) { open(checkNotNull(stream)) }
            }
        }
        scope.launch { player.position.collect(::updateLine) }
        // a track picked for this video beats the language setting, once mpv has listed the tracks
        scope.launch {
            val tracks = player.audioTracks.first { it.isNotEmpty() }
            val saved = settings.trackChoice(path, "audio")?.toIntOrNull()
            if (saved != null && tracks.any { it.id == saved } && saved != player.audioTrack.value) player.selectAudio(saved)
        }
        // save on every pause, so a crash or force quit loses little
        scope.launch { player.paused.drop(1).collect { if (it) savePosition() } }
        // Bluetooth headphones on a Mac, awake between lines
        if (keepsAudioAwake) scope.keepAudioAwake(player.paused)
    }

    private fun load(source: String, position: Double) {
        player.property("start", position.toString())
        // it waits at its saved position until the screen is ready to be seen (start)
        player.setPaused(true)
        player.load(source)
    }

    private fun open(stream: ServerStream) {
        val opened = stream.open()
        synchronized(loading) {
            if (closed) return stream.release()
            if (opened is Opening.Ready) load(opened.source, stream.startAt)
            _opening.value = opened
        }
    }

    /** Called once the player can be seen: plays the video, unless [play] is false (the tutorial holds it). */
    fun start(play: Boolean) {
        if (closed) return
        val first = !started
        started = true
        if (first) reports?.let(::report)
        if (play) play()
    }

    private fun report(reports: ProgressReports) {
        reports.start(scope, { player.position.value }, { player.duration.value }, { player.paused.value })
        scope.launch { player.paused.drop(1).collect { reports.now() } }
    }

    fun close() {
        synchronized(loading) { closed = true }
        savePosition()
        val position = player.position.value
        val looked = player.duration.value <= 0 || RecentVideos.skimmed(sitting.seconds, player.duration.value)
        previews.close()
        _tracks.value.forEach { it.pictures?.close() }
        scope.cancel()
        player.command("stop")
        if (stream != null) {
            // a quick look leaves the server's place as it was, too
            if (started) stream.stopped(if (looked) stream.startAt else position)
            stream.release()
        }
    }

    /** Loads the video's tracks, restoring any earlier choices for this video. */
    fun setTracks(given: List<SubtitleTrack>): Unit = synchronized(loading) {
        // A model download may finish during the animation after leaving the player.
        if (closed) return
        val all = given.map(::shown)
        _tracks.value = all
        _chosen.value = all.filter { it.chosen }.map { it.name }
        for (track in all) {
            val pictures = track.pictures ?: continue
            pictures.onRead = { _linesRead.update { it + 1 } }
            pictures.start()
        }
        val secondaryKey = settings.trackChoice(path, "secondary")
        val restoredSecondary = SubtitleFiles.savedTrack(all, secondaryKey) {
            settings.setTrackChoice(path, "secondary", it)
        }
        val savedPrimary = settings.trackChoice(path, "primary")
        val primary = SubtitleFiles.savedTrack(all, savedPrimary) {
            settings.setTrackChoice(path, "primary", it)
        } ?: SubtitleFiles.studyFallback(all, SubtitleFiles.pickPrimary(all, settings.targetLanguage), restoredSecondary)
        val savedSecondary = restoredSecondary?.name ?: secondaryKey
        val defaultSecondary = { SubtitleFiles.pickSecondary(all, primary, settings.peekLanguage) }
        _primary.value = primary
        _secondary.value = when (savedSecondary) {
            null -> defaultSecondary()
            "" -> null
            else -> restoredSecondary ?: defaultSecondary()
        }
        automaticTranslation = savedSecondary == null ||
            (savedSecondary.isNotEmpty() && _secondary.value?.name != savedSecondary)
        updateLine(player.position.value)
    }

    /**
     * Adds [track], read from a file just chosen for this video, in place of one of its name chosen
     * before. Use [asTranslation] to assign an explicit role, or leave it unset to infer from language.
     * Returns it as shown, lined up if it was.
     */
    fun addChosen(given: SubtitleTrack, asTranslation: Boolean? = null): SubtitleTrack {
        val track = shown(if (given.chosen) given else given.copy(chosen = true))
        val replaced = _tracks.value.filter { it.chosen && it.name == track.name }
        _tracks.value = listOf(track) + (_tracks.value - replaced.toSet())
        // StateFlow can keep an equal track. Select that instance with the new file's original timing.
        val added = _tracks.value.firstOrNull { it == track } ?: track
        if (added !== track) originals[added] = originals.remove(track) ?: track
        _chosen.value = _chosen.value.filter { it != track.name } + track.name
        if (asTranslation ?: SubtitleFiles.isTranslation(track, _primary.value, settings.targetLanguage, settings.peekLanguage)) {
            if (_primary.value in replaced) {
                val saved = settings.trackChoice(path, "primary")
                if (saved == track.choiceKey || saved == track.name) settings.clearTrackChoice(path, "primary")
                _primary.value = SubtitleFiles.pickPrimary(_tracks.value - track, settings.targetLanguage)
                updateLine(player.position.value)
            }
            selectSecondary(added)
        } else {
            forgetRemovedTranslation(replaced)
            selectPrimary(added)
        }
        return added
    }

    /** Takes away the track read from the chosen file [name]; what was studied or peeked at in it goes back to the default. */
    fun removeChosen(name: String) {
        val gone = _tracks.value.filter { it.chosen && it.name == name }.toSet()
        if (gone.isEmpty()) return
        _tracks.value = _tracks.value - gone
        _chosen.value = _chosen.value - name
        val all = _tracks.value
        if (_primary.value in gone) {
            _primary.value = SubtitleFiles.pickPrimary(all, settings.targetLanguage)
            settings.setTrackChoice(path, "primary", _primary.value?.choiceKeyIn(all) ?: "")
        }
        forgetRemovedTranslation(gone)
        updateAutomaticTranslation(_primary.value)
        updateLine(player.position.value)
    }


    /** Each track shown, lined up or not, to the track as it came; by identity. */
    private val originals = java.util.Collections.synchronizedMap(java.util.IdentityHashMap<SubtitleTrack, SubtitleTrack>())

    /** [track] as it was lined up with this video, if it was, remembering it as it came. */
    private fun shown(track: SubtitleTrack): SubtitleTrack {
        // Late picture tracks arrive alongside the current tracks. Keep any already timed copy.
        if (original(track) !== track) return track
        val timed = timings?.timed(path, track) ?: track
        originals[timed] = track
        return timed
    }

    override val timingKey: String get() = path

    /** [track] as it came, before any lining up. */
    override fun original(track: SubtitleTrack): SubtitleTrack = originals[track] ?: track

    /** Shows [track] as it's lined up now, after it was lined up or that was undone; what was studied or peeked at in it stays so. */
    override fun retime(track: SubtitleTrack): SubtitleTrack {
        val first = original(track)
        val now = shown(first)
        // StateFlow keeps the existing instance for equal tracks. Keep its original times too.
        if (now == track) {
            if (now !== track) originals.remove(now)
            return track
        }
        originals.remove(track)
        synchronized(translationLock) {
            _tracks.value = _tracks.value.map { if (it === track) now else it }
            if (_primary.value === track) _primary.value = now
            if (_secondary.value === track) _secondary.value = now
        }
        updateLine(player.position.value)
        return now
    }

    // Only the user choosing None should switch off translation.
    private fun forgetRemovedTranslation(removed: Collection<SubtitleTrack>) = synchronized(translationLock) {
        if (!automaticTranslation && _secondary.value in removed) {
            settings.clearTrackChoice(path, "secondary")
            automaticTranslation = true
        }
    }

    // A fallback study track can become the translation when the study language arrives.
    private fun updateAutomaticTranslation(study: SubtitleTrack?) {
        if (!automaticTranslation) return
        // The user can choose a translation or adjust timing while a source search checks languages.
        while (true) {
            val available = _tracks.value
            val suggested = SubtitleFiles.pickSecondary(available, study, settings.peekLanguage)
            synchronized(translationLock) {
                if (!automaticTranslation) return
                if (_tracks.value === available) {
                    _secondary.value = suggested
                    return
                }
            }
        }
    }

    fun selectPrimary(track: SubtitleTrack) {
        updateAutomaticTranslation(track)
        _primary.value = track
        settings.setTrackChoice(path, "primary", track.choiceKeyIn(_tracks.value))
        updateLine(player.position.value)
    }

    fun selectSecondary(track: SubtitleTrack?) = synchronized(translationLock) {
        automaticTranslation = false
        _secondary.value = track
        settings.setTrackChoice(path, "secondary", track?.choiceKeyIn(_tracks.value) ?: "")
    }

    fun selectAudio(track: AudioTrack) {
        player.selectAudio(track.id)
        settings.setTrackChoice(path, "audio", track.id.toString())
    }

    override fun shiftOffset(delta: Double) {
        val rounded = Math.round((_offset.value + delta) * 10) / 10.0
        _offset.value = rounded
        settings.setSubtitleOffset(path, rounded)
        updateLine(player.position.value)
    }

    fun setAutoPause(enabled: Boolean) {
        settings.updateAutoPause(enabled)
        keepPlaying = false
        // turned off, it doesn't stop even once
        if (!enabled) stopAfterLine = -1
        autoPausedLine = _lineIndex.value.takeIf { enabled && !_lineActive.value } ?: -1
    }

    // what the user asks for is never a stop at a line's end; pausing again while stopped changes nothing
    fun togglePause() {
        _stoppedAtLine.value = false
        player.togglePause()
    }

    private var choosingModels = false
    private var resumeAfterModels = false

    /** The prompt can open either before or after the player starts. */
    fun choosingModels(open: Boolean) {
        if (closed || choosingModels == open) return
        choosingModels = open
        if (open) {
            resumeAfterModels = started && player.propertyString("pause") == "no"
            if (resumeAfterModels) player.setPaused(true)
        } else if (resumeAfterModels) {
            resumeAfterModels = false
            play()
        }
    }

    fun pause() {
        resumeAfterModels = false
        if (!player.paused.value) _stoppedAtLine.value = false
        player.setPaused(true)
    }

    fun play() {
        if (choosingModels) {
            resumeAfterModels = true
            return
        }
        _stoppedAtLine.value = false
        player.setPaused(false)
    }

    fun seekTo(seconds: Double) {
        player.seek(seconds.coerceAtLeast(0.0))
        updateLine(seconds)
        if (started) reports?.now()
    }

    fun seekBy(seconds: Double) = seekTo(player.position.value + seconds)

    /**
     * Jump to a line and play it. With [stopAtEnd] it pauses when that line finishes; otherwise
     * it plays on past the end of the line, holding off the stop-at-end setting ([keepPlaying]).
     */
    fun playLine(index: Int, stopAtEnd: Boolean = false) {
        val cue = _primary.value?.cues?.getOrNull(index) ?: return
        autoPausedLine = -1
        stopAfterLine = if (stopAtEnd) index else -1
        keepPlaying = !stopAtEnd
        seekTo(cue.start + _offset.value)
        play()
    }

    fun replayLine(stopAtEnd: Boolean = false) {
        val index = _lineIndex.value
        playLine(if (index >= 0) index else 0, stopAtEnd)
    }

    fun previousLine(stopAtEnd: Boolean = false) {
        val index = _lineIndex.value
        val cue = _primary.value?.cues?.getOrNull(index)
        val target = when {
            // stopped partway through a line, or at its end: back to its start, to hear it again
            player.paused.value && cue != null && player.position.value - _offset.value > cue.start + REPLAY_MARGIN -> index
            // between lines, "previous" means the line that just finished
            index >= 0 && !_lineActive.value -> index
            else -> index - 1
        }
        playLine(target.coerceAtLeast(0), stopAtEnd)
    }

    /**
     * Forward one line. While paused the first press only carries on playing, so the rest of the
     * line and the pause after it aren't skipped; pressing again, now that it plays, jumps to the
     * line ahead.
     */
    fun nextLine(stopAtEnd: Boolean = false) {
        val cues = _primary.value?.cues ?: return
        if (player.paused.value) return resume(stopAtEnd)
        playLine((_lineIndex.value + 1).coerceAtMost(cues.lastIndex), stopAtEnd)
    }

    /** Carries on from where playback stopped, without seeking. */
    private fun resume(stopAtEnd: Boolean) {
        // the line ahead is the current one while it's still on screen, otherwise the next one
        val ahead = if (_lineActive.value) _lineIndex.value else _lineIndex.value + 1
        stopAfterLine = if (stopAtEnd) ahead else -1
        keepPlaying = !stopAtEnd
        // autoPausedLine is left alone: it's what stops us pausing again on the line we just left
        play()
    }

    fun savePosition() {
        if (!started) return
        // a stream that hasn't come in yet has no place to keep
        if (stream != null && player.duration.value <= 0) return
        // a quick look leaves the video as it was
        if (RecentVideos.skimmed(sitting.seconds, player.duration.value)) return
        settings.savePosition(path, player.position.value, player.duration.value)
        if (RecentVideos.finished(player.position.value, player.duration.value)) stream?.finished()
    }

    private fun updateLine(videoTime: Double) {
        val track = _primary.value ?: return
        // subtitle clock: shifted subtitles show later (positive offset) or earlier
        val time = videoTime - _offset.value
        val index = track.indexAt(time)
        val active = index >= 0 && time < track.cues[index].end
        _lineIndex.value = index
        _lineActive.value = active
        // picture tracks: read what's on screen (and just after it) before anything else
        track.pictures?.want(index.coerceAtLeast(0))
        _secondary.value?.pictures?.wantAt(time)

        // a picture line's text may not be read yet; it's copied once it is
        val text = track.cues.getOrNull(index)?.text.orEmpty()
        if (active && index != lastCopiedLine && settings.copyLines && text.isNotEmpty()) {
            lastCopiedLine = index
            runCatching {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            }
        }

        val stopHere = (settings.autoPause && !keepPlaying) || index == stopAfterLine
        if (stopHere && index >= 0 && index != autoPausedLine && !player.paused.value) {
            val cue = track.cues[index]
            if (time >= cue.end - END_MARGIN && time < cue.end + 1.0) {
                autoPausedLine = index
                stopAfterLine = -1
                _stoppedAtLine.value = true
                player.setPaused(true)
            }
        }
    }

    companion object {
        /** Pause slightly early so the next line's first syllable isn't heard. */
        private const val END_MARGIN = 0.05
        /** Paused less than this into a line counts as at its start, where "previous" goes further back. */
        private const val REPLAY_MARGIN = 0.5
    }
}
