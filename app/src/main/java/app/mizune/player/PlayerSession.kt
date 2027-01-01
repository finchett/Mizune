package app.mizune.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import app.mizune.library.RecentVideos
import app.mizune.library.Sitting
import app.mizune.library.Titles
import app.mizune.Prefs
import app.mizune.media.AudioTrack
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import `is`.xyz.mpv.MPVLib

/**
 * Playback state and line-by-line navigation for one video. [videoUri] is what its progress and
 * choices are kept under: the file's address, or for a video on a media server (with its [stream])
 * its key.
 */
class PlayerSession(
    private val context: Context,
    private val prefs: Prefs,
    val videoUri: String,
    val videoName: String,
    private val stream: ServerStream? = null,
    /** How this video's tracks were lined up with it; null for none. */
    private val timings: TrackTimings? = null,
) : MpvView.Listener, TimedPlayer {
    /** What mpv and the card cutters read: the video's address, or for a server's video its address on the app's proxy. */
    @Volatile var source: String = videoUri

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reports = stream?.let(::ProgressReports)

    /** The video's name as the library shows it, for Anki cards and the notification. */
    val title: String
        get() = if (prefs.tidyNames) Titles.clean(videoName) else videoName.substringBeforeLast('.')

    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: MpvView? = null

    private val _position = MutableStateFlow(prefs.position(videoUri))
    override val position: StateFlow<Double> = _position.asStateFlow()

    private val _duration = MutableStateFlow(0.0)
    val duration: StateFlow<Double> = _duration.asStateFlow()

    private val _paused = MutableStateFlow(true)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _primary = MutableStateFlow<SubtitleTrack?>(null)
    override val primary: StateFlow<SubtitleTrack?> = _primary.asStateFlow()

    private val translationLock = Any()
    // A saved translation can be temporarily unavailable. Keep the choice for when it returns.
    @Volatile private var automaticTranslation = prefs.trackChoice(videoUri, "secondary") == null
    private val _secondary = MutableStateFlow<SubtitleTrack?>(null)
    override val secondary: StateFlow<SubtitleTrack?> = _secondary.asStateFlow()

    private val _audioTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    /** The video's audio tracks, read when mpv has loaded it. */
    val audioTracks: StateFlow<List<AudioTrack>> = _audioTracks.asStateFlow()

    private val _audioTrack = MutableStateFlow<Int?>(null)
    /** The [AudioTrack.id] playing, or null for none. */
    val audioTrack: StateFlow<Int?> = _audioTrack.asStateFlow()

    private val _linesRead = MutableStateFlow(0)
    /** Goes up as lines of picture tracks are read, so what shows their text can redraw. */
    val linesRead: StateFlow<Int> = _linesRead.asStateFlow()

    private val _tracks = MutableStateFlow<List<SubtitleTrack>>(emptyList())
    val tracks: StateFlow<List<SubtitleTrack>> = _tracks.asStateFlow()

    /** Subtitle shift in seconds; positive means subtitles appear later. */
    private val _offset = MutableStateFlow(prefs.subtitleOffset(videoUri))
    override val offset: StateFlow<Double> = _offset.asStateFlow()

    /** Cue on screen now, or the last one that started (-1 before the first line). */
    private val _lineIndex = MutableStateFlow(-1)
    val lineIndex: StateFlow<Int> = _lineIndex.asStateFlow()

    /** Whether [lineIndex] is actually being spoken/shown right now. */
    private val _lineActive = MutableStateFlow(false)
    val lineActive: StateFlow<Boolean> = _lineActive.asStateFlow()

    private val _autoPause = MutableStateFlow(prefs.autoPause)
    val autoPause: StateFlow<Boolean> = _autoPause.asStateFlow()

    private val _ended = MutableStateFlow(false)
    /** True once playback reaches the end of the file (cleared by seeking). */
    val ended: StateFlow<Boolean> = _ended.asStateFlow()

    private val _fill = MutableStateFlow(prefs.videoFill)
    val fill: StateFlow<Boolean> = _fill.asStateFlow()

    private val _pictureUp = MutableStateFlow(false)
    /**
     * Whether the video's picture is up, ready to play; also true when it couldn't be played, as
     * nothing more is coming.
     */
    val pictureUp: StateFlow<Boolean> = _pictureUp.asStateFlow()

    /**
     * Whether [start] has been called. Until then the video waits paused where it's to start, and
     * that position isn't saved over the one already saved.
     */
    @Volatile var started = false
        private set

    private val _landscapeLock = MutableStateFlow(prefs.landscapeLock)
    val landscapeLock: StateFlow<Boolean> = _landscapeLock.asStateFlow()

    // pause when another app (or a call) takes the audio; we don't auto-resume
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
        )
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
        }, mainHandler)
        .build()
    private var hasFocus = false

    private var autoPausedLine = -1
    private var lastCopiedLine = -1
    private val sitting = Sitting()

    fun attach(view: MpvView) {
        this.view = view
        view.listener = this
    }

    fun detach() {
        savePosition()
        abandonFocus()
        view?.listener = null
        view = null
    }

    /** Stops reading picture tracks. For when the player goes, not just its view (which comes back on rotation). */
    fun release() {
        _tracks.value.forEach { it.pictures?.close() }
        scope.cancel()
        if (stream != null) {
            // a quick look leaves the server's place as it was, too
            val looked = _duration.value <= 0 || RecentVideos.skimmed(sitting.seconds, _duration.value)
            if (started) stream.stopped(if (looked) stream.startAt else _position.value)
            stream.release()
        }
    }

    private val _chosen = MutableStateFlow<List<String>>(emptyList())
    /** The names of the tracks read from files chosen for this video, in the order chosen. */
    val chosen: StateFlow<List<String>> = _chosen.asStateFlow()

    /** Loads the video's tracks, restoring any earlier choices for this video. */
    fun setTracks(given: List<SubtitleTrack>, givenPrimary: SubtitleTrack?, givenSecondary: SubtitleTrack?) {
        val all = given.map(::shown)
        fun same(track: SubtitleTrack?) = track?.let { all.getOrNull(given.indexOfFirst { g -> g === it }) }
        val defaultPrimary = same(givenPrimary)
        val defaultSecondary = same(givenSecondary)
        _tracks.value = all
        _chosen.value = all.filter { it.chosen }.map { it.name }
        for (track in all) {
            val pictures = track.pictures ?: continue
            pictures.onRead = { _linesRead.update { it + 1 } }
            pictures.start()
        }
        val secondaryKey = prefs.trackChoice(videoUri, "secondary")
        val restoredSecondary = SubtitleFiles.savedTrack(all, secondaryKey) {
            prefs.setTrackChoice(videoUri, "secondary", it)
        }
        val savedPrimary = prefs.trackChoice(videoUri, "primary")
        _primary.value = SubtitleFiles.savedTrack(all, savedPrimary) {
            prefs.setTrackChoice(videoUri, "primary", it)
        } ?: SubtitleFiles.studyFallback(all, defaultPrimary, restoredSecondary)
        val savedSecondary = restoredSecondary?.name ?: secondaryKey
        _secondary.value = when (savedSecondary) {
            null -> defaultSecondary
            "" -> null
            else -> restoredSecondary ?: defaultSecondary
        }
        automaticTranslation = savedSecondary == null ||
            (savedSecondary.isNotEmpty() && _secondary.value?.name != savedSecondary)
        // The suggested translation was picked before the saved study track was restored.
        val study = _primary.value
        if (study != defaultPrimary && automaticTranslation) {
            updateAutomaticTranslation(_tracks.value.firstOrNull { it == study })
        }
        updateLine(_position.value)
    }

    /**
     * Adds [track], read from a file just chosen for this video, in place of one of its name chosen
     * before. Use [asTranslation] to assign an explicit role, or leave it unset to infer from language.
     * Returns it as shown, lined up if it was.
     */
    fun addChosen(given: SubtitleTrack, asTranslation: Boolean? = null): SubtitleTrack {
        val track = shown(if (given.chosen) given else given.copy(chosen = true))
        val replaced = _tracks.value.filter { it.chosen && it.name == track.name }.toSet()
        _tracks.value = listOf(track) + (_tracks.value - replaced)
        // StateFlow can keep an equal track. Select that instance with the new file's original timing.
        val added = _tracks.value.firstOrNull { it == track } ?: track
        if (added !== track) originals[added] = originals.remove(track) ?: track
        _chosen.value = _chosen.value.filter { it != track.name } + track.name
        if (asTranslation ?: SubtitleFiles.isTranslation(track, _primary.value, prefs.targetLanguage, prefs.peekLanguage)) {
            if (_primary.value in replaced) {
                val saved = prefs.trackChoice(videoUri, "primary")
                if (saved == track.choiceKey || saved == track.name) prefs.clearTrackChoice(videoUri, "primary")
                _primary.value = SubtitleFiles.pickPrimary(_tracks.value - track, prefs.targetLanguage)
                updateLine(_position.value)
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
            _primary.value = SubtitleFiles.pickPrimary(all, prefs.targetLanguage)
            prefs.setTrackChoice(videoUri, "primary", _primary.value?.choiceKeyIn(all) ?: "")
        }
        forgetRemovedTranslation(gone)
        updateAutomaticTranslation(_primary.value)
        updateLine(_position.value)
    }


    /** Each track shown, lined up or not, to the track as it came; by identity. */
    private val originals = java.util.Collections.synchronizedMap(java.util.IdentityHashMap<SubtitleTrack, SubtitleTrack>())

    /** [track] as it was lined up with this video, if it was, remembering it as it came. */
    private fun shown(track: SubtitleTrack): SubtitleTrack {
        // Late picture tracks arrive alongside the current tracks. Keep any already timed copy.
        if (original(track) !== track) return track
        val timed = timings?.timed(videoUri, track) ?: track
        originals[timed] = track
        return timed
    }

    override val timingKey: String get() = videoUri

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
        updateLine(_position.value)
        return now
    }

    // Only the user choosing None should switch off translation.
    private fun forgetRemovedTranslation(removed: Collection<SubtitleTrack>) = synchronized(translationLock) {
        if (!automaticTranslation && _secondary.value in removed) {
            prefs.clearTrackChoice(videoUri, "secondary")
            automaticTranslation = true
        }
    }

    // A fallback study track can become the translation when the study language arrives.
    private fun updateAutomaticTranslation(study: SubtitleTrack?) {
        if (!automaticTranslation) return
        // The user can choose a translation or adjust timing while a source search checks languages.
        while (true) {
            val available = _tracks.value
            val suggested = SubtitleFiles.pickSecondary(available, study, prefs.peekLanguage)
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
        prefs.setTrackChoice(videoUri, "primary", track.choiceKeyIn(_tracks.value))
        updateLine(_position.value)
    }

    fun selectSecondary(track: SubtitleTrack?) = synchronized(translationLock) {
        automaticTranslation = false
        _secondary.value = track
        prefs.setTrackChoice(videoUri, "secondary", track?.choiceKeyIn(_tracks.value) ?: "")
    }

    fun selectAudio(track: AudioTrack) {
        if (view == null) return
        MPVLib.setPropertyString("aid", track.id.toString())
        _audioTrack.value = track.id
        prefs.setTrackChoice(videoUri, "audio", track.id.toString())
    }

    override fun shiftOffset(delta: Double) = setOffset(offset.value + delta)

    fun setOffset(seconds: Double) {
        val rounded = Math.round(seconds * 10) / 10.0
        _offset.value = rounded
        prefs.setSubtitleOffset(videoUri, rounded)
        updateLine(_position.value)
    }

    fun setAutoPause(enabled: Boolean) {
        _autoPause.value = enabled
        prefs.autoPause = enabled
        autoPausedLine = _lineIndex.value.takeIf { enabled && _lineActive.value.not() } ?: -1
    }

    fun setFill(fill: Boolean) {
        _fill.value = fill
        prefs.videoFill = fill
        view?.setFill(fill)
    }

    fun setLandscapeLock(locked: Boolean) {
        _landscapeLock.value = locked
        prefs.landscapeLock = locked
    }

    /** Called once the player can be seen: plays the video, unless [play] is false (the gesture guide holds it). */
    fun start(play: Boolean) {
        val first = !started
        started = true
        if (first) reports?.start(scope, { _position.value }, { _duration.value }, { _paused.value })
        if (play) play()
    }

    /** Where a media server's video starts, once the server has been asked. */
    fun startAt(seconds: Double) {
        _position.value = seconds
    }

    fun togglePause() {
        val v = view ?: return
        v.paused = !v.paused
    }

    fun pause() {
        view?.paused = true
    }

    fun play() {
        view?.paused = false
    }

    fun seekTo(seconds: Double) {
        _ended.value = false
        view?.seek(seconds)
        _position.value = seconds
        updateLine(seconds)
        if (started) reports?.now()
    }

    /** Jump to a line and play it (it will stop at its end when auto-pause is on). */
    fun playLine(index: Int) {
        val cues = _primary.value?.cues ?: return
        val cue = cues.getOrNull(index) ?: return
        autoPausedLine = -1
        seekTo((cue.start + _offset.value).coerceAtLeast(0.0))
        play()
    }

    fun replayLine() {
        val index = _lineIndex.value
        if (index >= 0) playLine(index) else playLine(0)
    }

    fun previousLine() {
        val index = _lineIndex.value
        val cue = _primary.value?.cues?.getOrNull(index)
        val target = when {
            // stopped partway through a line, or at its end: back to its start, to hear it again
            _paused.value && cue != null && _position.value - _offset.value > cue.start + REPLAY_MARGIN -> index
            // between lines, "previous" means the line that just finished
            index >= 0 && !_lineActive.value -> index
            else -> index - 1
        }
        playLine(target.coerceAtLeast(0))
    }

    /**
     * Forward one line, always jumping to it. Unlike the desktop keys, a swipe doesn't carry on
     * from a pause: a tap already means play, so "next" can just mean next.
     */
    fun nextLine() {
        val cues = _primary.value?.cues ?: return
        playLine((_lineIndex.value + 1).coerceAtMost(cues.lastIndex))
    }

    fun savePosition() {
        if (!started) return
        // a stream that hasn't come in yet has no place to keep
        if (stream != null && _duration.value <= 0) return
        // a quick look leaves the video as it was
        if (RecentVideos.skimmed(sitting.seconds, _duration.value)) return
        prefs.savePosition(videoUri, _position.value, _duration.value)
        if (RecentVideos.finished(_position.value, _duration.value)) stream?.finished()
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
        if (active && index != lastCopiedLine && prefs.copyLines && text.isNotEmpty()) {
            lastCopiedLine = index
            mainHandler.post { copyToClipboard(text) }
        }

        if (_autoPause.value && index >= 0 && index != autoPausedLine && !_paused.value) {
            val cue = track.cues[index]
            if (time >= cue.end - END_MARGIN && time < cue.end + 1.0) {
                autoPausedLine = index
                mainHandler.post { pause() }
            }
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("subtitle", text))
    }

    // MpvView.Listener (called on mpv's event thread, except onFileLoaded)

    override fun onFileLoaded() {
        val tracks = AudioTrack.fromMpv { runCatching { MPVLib.getPropertyString(it) }.getOrNull() }
        _audioTracks.value = tracks
        // a track picked for this video beats the language setting
        val saved = prefs.trackChoice(videoUri, "audio")?.toIntOrNull()
        if (saved != null && tracks.any { it.id == saved }) MPVLib.setPropertyString("aid", saved.toString())
        _audioTrack.value = runCatching { MPVLib.getPropertyString("aid")?.toIntOrNull() }.getOrNull()
    }

    override fun onPlaybackRestart() {
        _pictureUp.value = true
    }

    // before the picture is up, the end of the file is it failing to play
    override fun onEndFile() {
        _pictureUp.value = true
    }

    override fun onTimePos(seconds: Double) {
        _position.value = seconds
        updateLine(seconds)
    }

    override fun onEndReached() {
        _ended.value = true
        mainHandler.post { savePosition() }
    }

    override fun onDuration(seconds: Double) {
        _duration.value = seconds
    }

    override fun onPause(paused: Boolean) {
        _paused.value = paused
        if (started) reports?.now()
        mainHandler.post {
            if (paused) savePosition() else requestFocus()
        }
    }

    private fun requestFocus() {
        if (hasFocus) return
        hasFocus = audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        audioManager?.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    companion object {
        /** Pause slightly early so the next line's first syllable isn't heard. */
        private const val END_MARGIN = 0.05
        /** Paused less than this into a line counts as at its start, where "previous" goes further back. */
        private const val REPLAY_MARGIN = 0.5
    }
}
