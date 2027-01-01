package app.mizune.ui

import app.mizune.anki.MinedWord
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.CatalogDictionaries
import app.mizune.anki.PhoneCardMedia
import `is`.xyz.mpv.MPVLib
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.graphics.Shadow
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.platform.LocalView
import android.view.RoundedCorner
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.SideEffect
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.mizune.library.LibraryFile
import app.mizune.library.formatTime
import app.mizune.App
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.mizune.PlayerVideo
import app.mizune.following
import app.mizune.nextInFolder
import app.mizune.title
import app.mizune.player.ServerPreviewSource
import app.mizune.servers.Opening
import app.mizune.servers.SubtitleProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.TermEntry
import app.mizune.player.MpvView
import app.mizune.player.PlaybackService
import app.mizune.player.PlayerCommand
import app.mizune.triggers.ShoulderTriggers
import app.mizune.player.PlayerCommands
import app.mizune.player.PlayerSession
import app.mizune.subs.Cue
import app.mizune.subs.ImageSubtitles
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.translationFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.sign


/** Seconds covered by dragging across the full width of the video at normal speed. */
private const val SCRUB_SECONDS_PER_WIDTH = 90.0

/** Rounded-corners appearance: gap between the cards and their corner radius. */
private val CARD_GAP = 6.dp
private val FALLBACK_CARD_RADIUS = 16.dp
private val MIN_CARD_RADIUS = 10.dp
private val LocalRoundedCorners = compositionLocalOf { false }
private val LocalCardRadius = compositionLocalOf { FALLBACK_CARD_RADIUS }

/**
 * The phone's own display corner radius, minus the card gap so the curves stay concentric
 * with the screen's corners. Falls back to a plain rounded corner if the device doesn't say.
 */
@Composable
private fun deviceCardRadius(): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    return remember(view, density) {
        // Android 12 and later say what their corners are; before that, use the fallback
        val radiusPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius
        } else null
        val radius = radiusPx?.takeIf { it > 0 }?.let { with(density) { it.toDp() } }
        // some phones report a much smaller radius than they actually look, so keep a floor
        radius?.coerceAtLeast(MIN_CARD_RADIUS) ?: FALLBACK_CARD_RADIUS
    }
}

private const val MIN_VIDEO_FRACTION = 0.25f
private const val MAX_VIDEO_FRACTION = 0.6f
private const val MIN_PANEL_FRACTION = 0.28f
private const val MAX_PANEL_FRACTION = 0.5f

/**
 * Held sideways, let go nearer the edge than this share of the width, the panel goes off screen
 * (full screen, for watching).
 */
private const val HIDE_PANEL_BELOW = MIN_PANEL_FRACTION / 2

private val RESIZE_ZONE_WIDTH = 40.dp

/** Held sideways, the zone is wider, so putting the panel away doesn't take aim. */
private val SIDE_ZONE_WIDTH = 96.dp

/** With the panel off screen, how far in from the screen's edge its edge is kept. */
private val HIDDEN_EDGE_INSET = 20.dp

/** How long the grip shows, put away, where the panel can be pulled back from. */
private const val GRIP_SHOWN_MS = 1500L

/** How long it shows for a video opened (or turned sideways) with the panel already away. */
private const val GRIP_SHOWN_OPENING_MS = 400L

/**
 * Drags from anywhere along the video/panel edge move it: a finger put down within half of
 * [zoneWidth] of [edge] (where the edge is, across it) and moved across. Watched ahead of
 * what's under it, which still gets taps, holds and drags along the edge.
 */
private fun Modifier.edgeDrag(
    vertical: Boolean,
    zoneWidth: Dp,
    edge: () -> Float,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) = pointerInput(vertical, zoneWidth) {
    val zone = zoneWidth.toPx()
    val slop = viewConfiguration.touchSlop
    fun across(offset: Offset) = if (vertical) offset.y else offset.x
    fun along(offset: Offset) = if (vertical) offset.x else offset.y
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (abs(across(down.position) - edge()) > zone / 2) return@awaitEachGesture
        var dragging = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed) break
                if (dragging) {
                    onDrag(across(change.positionChange()))
                    change.consume()
                    continue
                }
                // a second finger (a pinch) or a move along the edge is for what's under it
                if (event.changes.count { it.pressed } > 1) break
                val moved = change.position - down.position
                if (abs(along(moved)) > slop) break
                if (abs(across(moved)) > slop) {
                    dragging = true
                    onDrag(across(moved) - sign(across(moved)) * slop)
                    change.consume()
                }
            }
        } finally {
            if (dragging) onDragEnd()
        }
    }
}

/**
 * Rounds the right corners of the video that ends where this starts, [inset] in from the top and
 * bottom: the corners' outsides, in [color], drawn just left of this.
 */
private fun DrawScope.videoEndCorners(radius: Float, inset: Float, color: Color) {
    val top = inset
    val bottom = size.height - inset
    val corners = Path().apply {
        moveTo(0f, top)
        lineTo(0f, top + radius)
        arcTo(Rect(Offset(-radius, top + radius), radius), 0f, -90f, false)
        close()
        moveTo(0f, bottom)
        lineTo(0f, bottom - radius)
        arcTo(Rect(Offset(-radius, bottom - radius), radius), 0f, 90f, false)
        close()
    }
    drawPath(corners, color)
}

/**
 * A grip where the panel can be pulled back from, with it off screen (see [edgeDrag]), shown
 * while [visible]; nothing is drawn on the edge otherwise. Light or dark to stand out on [behind].
 */
@Composable
private fun PanelGrip(visible: Boolean, behind: Color, modifier: Modifier) {
    val color = if (behind.luminance() < 0.5f) Color.White.copy(alpha = 0.75f) else Color.Black.copy(alpha = 0.45f)
    Box(modifier, contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.width(4.dp).height(28.dp).background(color, RoundedCornerShape(3.dp)))
        }
    }
}

/** Share of the video width on each side where double tap jumps. */
private const val EDGE_ZONE = 0.15f
private const val JUMP_SECONDS = 5
/** Window for a second tap on a video edge to count as a double tap. */
private const val VIDEO_DOUBLE_TAP_MS = 180L
/** After a jump, further taps on the same edge within this window jump again. */
private const val JUMP_CONTINUE_MS = 600L

/** Window for a second tap on the study panel (or the video, with it off screen) to count as a double tap. */
private const val PANEL_DOUBLE_TAP_MS = 180L

/** Scrub speed multiplier when the finger has moved far up or down from where the drag began. */
private const val SCRUB_MAX_SPEED = 10.0

private val NO_SUBTITLES: String get() = tr("No text subtitles found for this video.")

private data class SelectedWord(val start: Int, val maxLength: Int = Int.MAX_VALUE)

@Composable
fun PlayerScreen(
    app: App,
    video: PlayerVideo,
    onBack: () -> Unit,
    onNextEpisode: (PlayerVideo) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // a media server's video has to be asked for first
    val stream = remember(video) { (video as? PlayerVideo.Server)?.let { app.serverStream(it.copy, it.fromStart) } }
    val session = remember(video) {
        PlayerSession(context.applicationContext, app.prefs, video.key, video.name.ifEmpty { "video" }, stream, app.subtitleSources.timings)
    }
    var opening by remember(video) {
        mutableStateOf<Opening>(if (video is PlayerVideo.Local) Opening.Ready(video.key) else Opening.Waiting)
    }
    LaunchedEffect(stream) {
        if (stream == null) return@LaunchedEffect
        try {
            val opened = withContext(Dispatchers.IO) { stream.open() }
            if (opened is Opening.Ready) {
                session.source = opened.source
                session.startAt(stream.startAt)
            }
            opening = opened
        } catch (e: CancellationException) {
            // left before the server answered
            stream.release()
            throw e
        }
    }
    // what follows it, which may take asking the servers
    val next by produceState<PlayerVideo?>(null, video) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val followed = app.following(context.applicationContext, video)
                if (followed.folder) (video as? PlayerVideo.Local)?.let(::nextInFolder) else followed.next
            }.onFailure { app.logError("next episode ${video.key}", it) }.getOrNull()
        }
    }
    val previews = remember(stream) { stream?.let { ServerPreviewSource { it.connection } } }

    // pause when the app is backgrounded and when headphones disconnect, but keep playing when
    // the phone is locked (the screen is already off when we're stopped by that)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val power = context.getSystemService(PowerManager::class.java)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> session.savePosition()
                Lifecycle.Event.ON_STOP -> if (power?.isInteractive != false) session.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        val noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = session.pause()
        }
        ContextCompat.registerReceiver(
            context,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            context.unregisterReceiver(noisyReceiver)
        }
    }

    // while playing, a foreground service keeps the app running with the screen off
    val playing = !session.paused.collectAsState().value
    LaunchedEffect(playing) {
        if (playing) PlaybackService.start(context, session.title) else PlaybackService.stop(context)
    }
    DisposableEffect(session) { onDispose { PlaybackService.stop(context) } }

    // shoulder triggers: only while the player is on screen and held in landscape, so presses
    // (and the taps the phone's game service injects alongside them) can't reach other apps
    val landscapeNow = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (app.prefs.shoulderTriggers && landscapeNow) {
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> ShoulderTriggers.start(context)
                    Lifecycle.Event.ON_STOP -> ShoulderTriggers.stop()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            ShoulderTriggers.start(context)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                ShoulderTriggers.stop()
            }
        }
    }

    // the rotation lock holds the player sideways (either way up); the library still turns freely
    val landscapeLock by session.landscapeLock.collectAsState()
    DisposableEffect(context, landscapeLock) {
        val activity = context as? Activity
        activity?.requestedOrientation =
            if (landscapeLock) ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
    }

    // hardware keys and triggers arrive as commands from outside the UI
    LaunchedEffect(session) {
        PlayerCommands.events.collect { command ->
            when (command) {
                PlayerCommand.PreviousLine -> session.previousLine()
                PlayerCommand.NextLine -> session.nextLine()
            }
        }
    }

    var subtitleStatus by remember { mutableStateOf<String?>(tr("Reading subtitles…")) }
    // the text tracks, read or not; picture tracks come in later
    var subtitlesRead by remember { mutableStateOf(false) }
    LaunchedEffect(video, opening) {
        val opened = opening
        if (opened is Opening.Waiting) return@LaunchedEffect
        if (opened is Opening.Failed) {
            subtitleStatus = null
            subtitlesRead = true
            return@LaunchedEffect
        }
        // why some of a media server's tracks are missing, and the video's own as the server said how to play it
        val problems = mutableListOf<SubtitleProblem>()
        val remote = stream?.connection
        val server = (video as? PlayerVideo.Server)?.copy?.account?.name.orEmpty()
        // the languages chosen in settings; a track picked for this video still wins
        fun useTracks(list: List<SubtitleTrack>) {
            val primary = SubtitleFiles.pickPrimary(list, app.prefs.targetLanguage)
            session.setTracks(list, primary, SubtitleFiles.pickSecondary(list, primary, app.prefs.peekLanguage))
            subtitleStatus = if (primary == null) {
                problems.firstOrNull()?.let { tr(it.message("{0}"), server) }
                    ?: remote?.let { (_, playback) -> app.serverSubtitles.pictureNote(playback, list)?.let { tr(it) } }
                    ?: NO_SUBTITLES
            } else {
                null
            }
        }
        val languages = listOfNotNull(app.prefs.targetLanguage, app.prefs.peekLanguage)
        // the files chosen for it come first, and play even when the video's own can't be read
        val chosenTracks = withContext(Dispatchers.IO) {
            runCatching { app.subtitleSources.tracks(video.key) }.onFailure { app.logError("chosen subtitles ${video.key}", it) }.getOrDefault(emptyList())
        }
        val own = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    video is PlayerVideo.Local -> app.subtitleLoader.load(video.file, video.siblings, languages)
                    remote != null -> app.serverSubtitles.load(video.key, remote.first, remote.second) { problems += it }
                    else -> emptyList()
                }
            }
        }.getOrElse {
            if (remote != null) {
                // The server may still have a usable picture track when it cannot send the text.
                if (problems.isEmpty()) problems += SubtitleProblem.of(it)
            } else if (chosenTracks.isEmpty()) {
                subtitleStatus = tr("Couldn't read subtitles: {0}", it.message)
                subtitlesRead = true
                return@LaunchedEffect
            }
            app.logError("subtitles ${video.key}", it)
            emptyList()
        }
        val text = chosenTracks + own
        useTracks(text)
        subtitlesRead = true

        // picture subtitles come in a moment later: their timing now, their text as they play
        withContext(Dispatchers.IO) {
            runCatching {
                val wanted = ImageSubtitles.languages(languages) { app.prefs.trackChoice(video.key, it) }
                when {
                    video is PlayerVideo.Local -> app.subtitleLoader.openPictureTracks(video.file, text, wanted)
                    remote != null -> app.serverSubtitles.openPictures(video.key, text, remote.second, wanted) { problems += it }
                    else -> emptyList()
                }
            }
        }
            .onSuccess { pictures ->
                // Files may have been added or removed while the picture tracks were being read.
                val current = session.tracks.value
                if (pictures.isNotEmpty()) {
                    val all = current + pictures
                    val primary = SubtitleFiles.pickPrimary(all, app.prefs.targetLanguage)
                    session.setTracks(all, primary, SubtitleFiles.pickSecondary(all, primary, app.prefs.peekLanguage))
                    subtitleStatus = null
                } else if (current.isEmpty() && problems.isNotEmpty()) {
                    subtitleStatus = tr(problems.first().message("{0}"), server)
                }
            }
            .onFailure {
                app.logError("picture subtitles ${video.key}", it)
                if (session.tracks.value.isEmpty()) {
                    subtitleStatus = if (remote == null) tr("Couldn't read picture subtitles")
                    else tr(SubtitleProblem.of(it).message("{0}"), server)
                }
            }

        // none in the language studied: the subtitle sources may have some
        val before = subtitleStatus
        findChosenSubtitles(app, session, video) { finding ->
            val none = session.tracks.value.isEmpty()
            when (finding) {
                is SubtitleSources.Finding.Looking -> if (none) subtitleStatus = tr("Looking on {0}…", finding.source.name)
                is SubtitleSources.Finding.LiningUp -> if (none) subtitleStatus = tr("Lining up subtitles from {0}…", finding.source.name)
                is SubtitleSources.Finding.Found -> subtitleStatus = null
                is SubtitleSources.Finding.Nothing ->
                    if (none) subtitleStatus = listOfNotNull((before ?: NO_SUBTITLES).trimEnd('.'), finding.note).joinToString(". ")
            }
        }
    }
    // the picture tracks' readers go with the player (not its view, which rotation recreates)
    DisposableEffect(session) { onDispose { session.release() } }

    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()

    var lookup by remember { mutableStateOf<ActiveLookup?>(null) }
    var hasDictionaries by remember { mutableStateOf(true) }
    val dictionarySetup by CatalogDictionaries.status.collectAsState()
    // A frequency list can finish importing while a video is open.
    val installed by remember {
        CatalogDictionaries.installs.map { states ->
            states.filterValues { it == CatalogDictionaries.Install.Done }.keys
        }.distinctUntilChanged()
    }.collectAsState(initial = emptySet())
    LaunchedEffect(dictionarySetup, installed) {
        hasDictionaries = withContext(Dispatchers.IO) { app.dictionaryDatabase.dictionaries().any { it.enabled && it.termCount > 0 } }
    }

    // each lookup gets a generation so a slow automatic lookup can't overwrite a newer one
    var lookupGeneration by remember { mutableIntStateOf(0) }

    // Once the viewer has tapped a word or used its card button, keep that lookup
    // until the line changes. Deck updates still recolour it and prepare the next line.
    var pinnedLookup by remember { mutableStateOf<SelectedWord?>(null) }

    fun lookupAt(text: String, start: Int, maxLength: Int): LookupResult =
        runCatching {
            if (maxLength == Int.MAX_VALUE) SubtitleLookup(app.lookup, text).at(start)
            else app.lookup.lookup(text, start, maxLength)
        }.onFailure { app.logError("lookup '$text' @$start", it) }.getOrNull()
            ?: LookupResult(text, start, 0, emptyList())

    /** Lookup the user asked for: a tapped character, or a dragged selection (max [maxLength]). */
    fun startLookup(
        line: Int, text: String, start: Int, maxLength: Int = Int.MAX_VALUE,
        showPopup: (() -> Unit)? = null,
    ) {
        val generation = ++lookupGeneration
        if (showPopup == null) {
            pinnedLookup = SelectedWord(start, maxLength)
            if (app.prefs.pauseOnLookup) session.pause()
            if (lookup?.lineIndex != line || lookup?.text != text) lookup = ActiveLookup(line, text, start)
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) { lookupAt(text, start, maxLength) }
            if (generation != lookupGeneration) return@launch
            // Leave playback and the current card alone if the tap found no word.
            if (showPopup != null) {
                if (session.lineIndex.value != line) return@launch
                if (result.entries.isEmpty() && hasDictionaries && dictionarySetup == null) return@launch
                showPopup()
                pinnedLookup = SelectedWord(start, maxLength)
                if (app.prefs.pauseOnLookup) session.pause()
            }
            lookup = ActiveLookup(line, text, start, result)
        }
    }

    val saveAction = cardAction(app, session, lookup) {
        if (pinnedLookup == null) pinnedLookup = lookup?.let { SelectedWord(it.start) }
        lookupGeneration++
    }
    val vocabulary = rememberVocabulary(app)
    val deck = vocabulary.dimmed
    var words by remember(installed) { mutableStateOf<LineWords?>(null) }
    val lineIndex by session.lineIndex.collectAsState()
    val linesRead by session.linesRead.collectAsState()
    // a picture line's text arrives after the line does; this changes when it does
    val lineText = remember(primary, lineIndex, linesRead) { primary?.cues?.getOrNull(lineIndex)?.text }
    val nextText = remember(primary, lineIndex, linesRead) { primary?.cues?.getOrNull(lineIndex + 1)?.text }
    var ahead by remember(deck, installed, dictionarySetup == null, hasDictionaries) {
        mutableStateOf<Pair<LineWords, ActiveLookup>?>(null)
    }
    suspend fun prepare(index: Int, text: String) = withContext(Dispatchers.IO) {
        val analyser = SubtitleLookup(app.lookup, text)
        val split = analyser.split()
        split to analyser.automatic(index, split, deck, vocabulary.colours, app::logError)
    }
    LaunchedEffect(lineIndex, lineText, hasDictionaries, dictionarySetup == null, installed, deck) {
        val text = lineText
        if (text.isNullOrEmpty()) {
            lookupGeneration++
            lookup = null
            words = null
            return@LaunchedEffect
        }
        val same = lookup?.lineIndex == lineIndex && lookup?.text == text
        if (!same) {
            pinnedLookup = null
            lookup = ActiveLookup(lineIndex, text, 0)
        }
        val index = lineIndex
        val selected = pinnedLookup
        if (selected == null) {
            val generation = ++lookupGeneration
            val (split, found) = ahead?.takeIf { it.second.lineIndex == index && it.first.text == text }
                ?: prepare(index, text)
            words = split
            if (generation == lookupGeneration && pinnedLookup == null) lookup = found
        } else if (words?.text != text) {
            // A dictionary finished installing. Keep the tapped word or the exact dragged range.
            val generation = ++lookupGeneration
            val (split, found) = withContext(Dispatchers.IO) {
                SubtitleLookup(app.lookup, text).split() to lookupAt(text, selected.start, selected.maxLength)
            }
            words = split
            if (generation == lookupGeneration) lookup = ActiveLookup(index, text, selected.start, found)
        }
        // Prepare both the spans and the card so the next line appears coloured immediately.
        val next = nextText?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        ahead = prepare(index + 1, next)
    }

    // covered until the picture, the subtitles and the line's lookup are all in, then played
    val pictureUp by session.pictureUp.collectAsState()
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(session) {
        // the server's answer comes first, which may take longer than the cover's limit
        val opened = snapshotFlow { opening }.first { it !is Opening.Waiting }
        if (opened is Opening.Failed) {
            loading = false
            return@LaunchedEffect
        }
        withTimeoutOrNull(LOADING_LIMIT_MS) {
            snapshotFlow {
                val cue = primary?.cues?.getOrNull(lineIndex)?.takeIf { it.text.isNotEmpty() }
                val looked = cue == null || lookup?.let { it.lineIndex == lineIndex && it.result != null } == true
                pictureUp && subtitlesRead && looked
            }.first { it }
        }
        loading = false
        session.start(play = app.prefs.gestureGuideSeen)
    }

    // read only during layout/drawing so dragging the divider never recomposes the screen. Held
    // sideways, dragged past the edge the panel goes off screen, for just watching. Held upright
    // it always stays: the bottom edge is the home swipe's, and full screen upright isn't much use.
    var panelHidden by remember { mutableStateOf(app.prefs.panelHidden) }
    val videoFraction = remember {
        mutableFloatStateOf(app.prefs.portraitVideoFraction.coerceIn(MIN_VIDEO_FRACTION, MAX_VIDEO_FRACTION))
    }
    val panelFraction = remember {
        mutableFloatStateOf(if (panelHidden) 0f else app.prefs.panelFraction.coerceIn(MIN_PANEL_FRACTION, MAX_PANEL_FRACTION))
    }
    // the panel only while any of it is on screen, without recomposing as the divider moves
    val panelOnScreenBeside by remember { derivedStateOf { panelFraction.floatValue > 0f } }
    val dividerScope = rememberCoroutineScope()
    /** Glides a let-go divider to where it settles. */
    fun settle(fraction: MutableFloatState, target: Float) {
        dividerScope.launch {
            animate(fraction.floatValue, target, animationSpec = tween(220)) { value, _ -> fraction.floatValue = value }
        }
    }
    fun hidePanel(hidden: Boolean) {
        panelHidden = hidden
        app.prefs.panelHidden = hidden
    }
    val paused by session.paused.collectAsState()

    // with the panel off screen, a word tapped in the line over the video opens its entries over
    // it, until they're closed (a tap on the video, or back) or the line changes. A tap closes them
    // and plays on, whatever paused it; back plays again only if opening them paused the video.
    var popupOpen by remember { mutableStateOf(false) }
    var resumeAfterPopup by remember { mutableStateOf(false) }
    LaunchedEffect(lineIndex, panelHidden, landscapeNow) {
        popupOpen = false
        resumeAfterPopup = false
    }
    fun openPopup() {
        if (!popupOpen) resumeAfterPopup = app.prefs.pauseOnLookup && !session.paused.value
        popupOpen = true
    }
    val closePopup = {
        popupOpen = false
        if (resumeAfterPopup) session.play()
        resumeAfterPopup = false
    }.takeIf { popupOpen }
    // and holding anywhere on the video, or on the line, shows the line in the peek language
    val haptics = LocalHapticFeedback.current
    var peeking by remember { mutableStateOf(false) }
    val onHold: (Boolean) -> Unit = remember(haptics) {
        { hold ->
            if (hold && !peeking) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            peeking = hold
        }
    }
    LaunchedEffect(panelHidden, landscapeNow) { peeking = false }

    val rounded = app.appearance.roundedCorners
    val gap = if (rounded) CARD_GAP else 0.dp
    val cardRadius = deviceCardRadius()
    val panelShape = if (rounded) RoundedCornerShape(cardRadius) else RectangleShape

    // first time in a video: show what all the gestures are
    var showGuide by remember { mutableStateOf(!app.prefs.gestureGuideSeen) }
    LaunchedEffect(showGuide) {
        if (showGuide) session.pause()
    }

    Surface(Modifier.fillMaxSize(), color = if (rounded) MaterialTheme.colorScheme.background else Color.Black) {
      CompositionLocalProvider(LocalRoundedCorners provides rounded, LocalCardRadius provides cardRadius) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            // with the panel off screen, back (the swipe in from either side) brings it back, rather
            // than leaving the video: the edges it could be pulled from are the system's
            BackHandler(enabled = panelHidden && landscape) {
                settle(panelFraction, app.prefs.panelFraction.coerceIn(MIN_PANEL_FRACTION, MAX_PANEL_FRACTION))
                hidePanel(false)
            }
            // and a word's entries open over the video close first
            BackHandler(enabled = closePopup != null) { closePopup?.invoke() }
            val portraitVideoHeight = maxWidth * 9 / 16
            // held sideways the video reaches the screen's bottom edge, where swipes are the system's
            // (home, switching apps) and can't be taken back: what's dragged there reaches above them
            val gestureBottom = with(LocalDensity.current) { WindowInsets.mandatorySystemGestures.getBottom(this).toDp() }
            val bottomClear = if (landscape) (gestureBottom - gap).coerceAtLeast(0.dp) else 0.dp
            val videoArea = @Composable { modifier: Modifier ->
              val opened = opening
              if (opened !is Opening.Ready) {
                // asking the server, or it wouldn't play the video
                Box(modifier.background(Color.Black)) {
                    if (opened is Opening.Failed) {
                        Text(
                            opened.displayMessage(),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
                        )
                        VideoButton(onBack, Modifier.align(Alignment.TopStart)) { CloseIcon(Color.White, diameter = 13.dp) }
                    }
                }
              } else
                VideoArea(
                    session = session,
                    video = video,
                    loading = loading,
                    source = opened.source,
                    startPosition = if (stream != null) stream.startAt else app.prefs.position(session.videoUri),
                    previews = previews,
                    audioLanguages = SubtitleFiles.mpvLanguages(app.prefs.targetLanguage),
                    nextEpisodeName = next?.let { if (it is PlayerVideo.Local) app.title(it.name) else it.name },
                    onNextEpisode = next?.let { n -> { onNextEpisode(n) } },
                    onBack = onBack,
                    dismiss = closePopup?.let { close ->
                        {
                            close()
                            session.play()
                        }
                    },
                    bottomClear = bottomClear,
                    lineGestures = panelHidden && landscape,
                    onHold = onHold,
                    overlay = if (panelHidden && landscape) {
                        { onTapVideo ->
                            val shownLookup = lookup.takeIf { popupOpen }
                            LineOverVideo(
                                app = app,
                                words = words,
                                vocabulary = vocabulary,
                                session = session,
                                textSize = app.prefs.subtitleSize,
                                peekOff = app.prefs.peekLanguage == null,
                                peeking = peeking,
                                onHold = onHold,
                                lookup = shownLookup,
                                saveAction = saveAction,
                                hasDictionaries = hasDictionaries,
                                dictionarySetup = dictionarySetup,
                                onLookup = { line, text, index ->
                                    val start = words?.takeIf { it.text == text }?.wordAt(index)?.first ?: index
                                    startLookup(line, text, start, showPopup = ::openPopup)
                                },
                                onSelect = { line, text, start, end ->
                                    startLookup(line, text, start, end - start, ::openPopup)
                                },
                                onTapVideo = onTapVideo,
                                bottomClear = bottomClear,
                            )
                        }
                    } else null,
                    // as wide as it is with the panel off screen
                    surfaceWidth = if (landscape) maxWidth - gap * 2 else null,
                    roundRight = !(landscape && panelOnScreenBeside),
                    modifier = modifier,
                )
            }
            val sidePanel = @Composable { modifier: Modifier ->
                StudyPanel(
                    app = app,
                    session = session,
                    status = subtitleStatus ?: NO_SUBTITLES.takeIf { opening is Opening.Ready },
                    words = words?.takeIf { it.text == lineText },
                    vocabulary = vocabulary,
                    lookup = lookup,
                    saveAction = saveAction,
                    hasDictionaries = hasDictionaries,
                    dictionarySetup = dictionarySetup,
                    onLookup = { line, text, start ->
                        val range = words?.takeIf { it.text == text }?.wordAt(start)
                        startLookup(line, text, range?.first ?: start)
                    },
                    onSelect = { line, text, start, end -> startLookup(line, text, start, end - start) },
                    modifier = modifier,
                )
            }
            if (landscape) {
                val totalWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
                val zonePx = with(LocalDensity.current) { SIDE_ZONE_WIDTH.toPx() }
                val insetPx = with(LocalDensity.current) { HIDDEN_EDGE_INSET.toPx() }
                val videoEndGap by animateDpAsState(if (panelHidden) gap else gap / 2, tween(220), label = "video end gap")
                val screenColor = if (rounded) MaterialTheme.colorScheme.background else Color.Black
                // put away, the panel shows for a moment where it can be pulled back from, and for as
                // long as the video is paused
                var showGrip by remember { mutableStateOf(false) }
                var opening by remember { mutableStateOf(true) }
                LaunchedEffect(panelHidden) {
                    val shown = if (opening) GRIP_SHOWN_OPENING_MS else GRIP_SHOWN_MS
                    opening = false
                    showGrip = panelHidden
                    if (panelHidden) {
                        delay(shown)
                        showGrip = false
                    }
                }
                // with the panel off screen the edge is kept a little in from the screen's, its zone
                // running off it
                fun edgeX() = (totalWidthPx * (1f - panelFraction.floatValue)).coerceAtMost(totalWidthPx - insetPx)
                Box(
                    Modifier
                        .fillMaxSize()
                        .edgeDrag(
                            vertical = false,
                            zoneWidth = SIDE_ZONE_WIDTH,
                            edge = ::edgeX,
                            onDrag = { dx ->
                                panelFraction.floatValue = (panelFraction.floatValue - dx / totalWidthPx)
                                    .coerceIn(0f, MAX_PANEL_FRACTION)
                            },
                            onDragEnd = {
                                val hide = panelFraction.floatValue < HIDE_PANEL_BELOW
                                val target = if (hide) 0f else panelFraction.floatValue.coerceIn(MIN_PANEL_FRACTION, MAX_PANEL_FRACTION)
                                settle(panelFraction, target)
                                hidePanel(hide)
                                if (!hide) app.prefs.panelFraction = target
                            },
                        ),
                ) {
                    Layout(
                        content = {
                            videoArea(Modifier.padding(start = gap, top = gap, bottom = gap, end = videoEndGap))
                            if (panelOnScreenBeside) {
                                // the video surface runs on under the gap and the panel: cover it. The
                                // video's right corners are rounded from here too, so they keep to the
                                // edge as it moves; the picture under them lags it a frame.
                                Box(
                                    Modifier.background(screenColor).then(
                                        if (rounded) Modifier.drawBehind { videoEndCorners(cardRadius.toPx(), gap.toPx(), screenColor) } else Modifier,
                                    ),
                                )
                                sidePanel(Modifier.padding(start = gap / 2, top = gap, end = gap, bottom = gap).clip(panelShape))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { measurables, constraints ->
                        val width = constraints.maxWidth
                        val height = constraints.maxHeight
                        val panelWidth = (width * panelFraction.floatValue).roundToInt()
                        val videoWidth = width - panelWidth
                        val video = measurables[0].measure(Constraints.fixed(videoWidth, height))
                        // narrower than its least, the panel keeps that width and goes off the edge,
                        // rather than squeezing its text
                        val panelLeast = (width * MIN_PANEL_FRACTION).roundToInt()
                        val coverStart = videoWidth - videoEndGap.roundToPx()
                        val cover = measurables.getOrNull(1)?.measure(Constraints.fixed(width - coverStart, height))
                        val panel = measurables.getOrNull(2)?.measure(Constraints.fixed(maxOf(panelWidth, panelLeast), height))
                        layout(width, height) {
                            video.place(0, 0)
                            cover?.place(coverStart, 0)
                            panel?.place(videoWidth, 0)
                        }
                    }
                    // mid-height on the edge, taking no layout space: the grip, and with the panel off
                    // screen, the part of the zone kept from the back swipe
                    PanelGrip(
                        visible = panelHidden && (showGrip || paused),
                        behind = screenColor,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset { IntOffset((edgeX() - zonePx / 2).roundToInt(), 0) }
                            .width(SIDE_ZONE_WIDTH)
                            .height(140.dp)
                            .systemGestureExclusion(),
                    )
                }
            } else {
                val totalHeightPx = with(LocalDensity.current) { maxHeight.toPx() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .edgeDrag(
                            vertical = true,
                            zoneWidth = RESIZE_ZONE_WIDTH,
                            edge = { totalHeightPx * videoFraction.floatValue },
                            onDrag = { dy ->
                                videoFraction.floatValue = (videoFraction.floatValue + dy / totalHeightPx)
                                    .coerceIn(MIN_VIDEO_FRACTION, MAX_VIDEO_FRACTION)
                            },
                            onDragEnd = { app.prefs.portraitVideoFraction = videoFraction.floatValue },
                        ),
                ) {
                    Layout(
                        content = {
                            videoArea(Modifier.padding(start = gap, top = gap, end = gap, bottom = gap / 2))
                            sidePanel(Modifier.padding(start = gap, top = gap / 2, end = gap, bottom = gap).clip(panelShape))
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { measurables, constraints ->
                        val width = constraints.maxWidth
                        val height = constraints.maxHeight
                        val videoHeight = (height * videoFraction.floatValue).roundToInt()
                        val video = measurables[0].measure(Constraints.fixed(width, videoHeight))
                        val panel = measurables[1].measure(Constraints.fixed(width, height - videoHeight))
                        layout(width, height) {
                            video.place(0, 0)
                            panel.place(0, videoHeight)
                        }
                    }
                }
            }
        }
        if (showGuide) {
            Box(Modifier.fillMaxSize().zIndex(10f)) {
                GestureGuide(onDismiss = {
                    showGuide = false
                    app.prefs.gestureGuideSeen = true
                    session.play()
                })
            }
        }
        LoadingCover(loading, Modifier.fillMaxSize().zIndex(11f))
      }
    }
}

/** The longest a video stays covered: past this, whatever hasn't come in comes in on view. */
private const val LOADING_LIMIT_MS = 4000L

/**
 * Full-bleed video. Tap toggles play/pause; dragging sideways scrubs.
 * A thin progress line sits on the bottom edge; time and a close button show while paused.
 * [overlay] (the line, with the panel off screen) goes over the video, given what a tap on the
 * video does; while [dismiss] is set, that tap calls it instead of playing or pausing. With
 * [lineGestures] (the panel off screen) it takes the panel's: swipes move a line at a time, a
 * double tap in the middle stops at the end of every line (the edges still jump), and a hold is
 * reported to [onHold]. Scrubbing is then on the seek line, while paused. The seek line, its touch
 * strip and the time sit [bottomClear] up from the bottom, out of the system's swipes.
 * With [surfaceWidth], the video surface keeps that width, running on past the right edge (whatever
 * is there must cover it), and the picture is kept to the part that shows: a surface that changes
 * size lags the rest of the screen, so the video would jump as the panel moves.
 * Without [roundRight], only the left corners are rounded: what's beside it rounds the others.
 * While [loading] (covered) the controls stay down, though the video waits paused.
 */
@Composable
private fun VideoArea(
    session: PlayerSession,
    video: PlayerVideo,
    loading: Boolean,
    source: String,
    startPosition: Double,
    previews: ServerPreviewSource?,
    audioLanguages: String,
    nextEpisodeName: String?,
    onNextEpisode: (() -> Unit)?,
    onBack: () -> Unit,
    dismiss: (() -> Unit)?,
    bottomClear: Dp,
    lineGestures: Boolean,
    onHold: (Boolean) -> Unit,
    overlay: (@Composable BoxScope.(onTapVideo: () -> Unit) -> Unit)?,
    surfaceWidth: Dp?,
    roundRight: Boolean,
    modifier: Modifier,
) {
    val ended by session.ended.collectAsState()
    val currentDismiss by rememberUpdatedState(dismiss)
    val currentOnHold by rememberUpdatedState(onHold)
    val haptics = LocalHapticFeedback.current

    var mpvView by remember { mutableStateOf<MpvView?>(null) }
    val paused by session.paused.collectAsState()
    val position by session.position.collectAsState()
    val duration by session.duration.collectAsState()

    var scrubTarget by remember { mutableStateOf<Double?>(null) }
    var scrubOffset by remember { mutableStateOf(0.0) }
    var scrubSpeed by remember { mutableStateOf(1.0) }
    var showOptions by remember { mutableStateOf(false) }
    val timingScope = rememberCoroutineScope()

    // a word in the middle for a moment: fill or fit, or stop at end of line on or off; the word
    // stays while it fades
    var noticeCount by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("") }
    var showNotice by remember { mutableStateOf(false) }
    LaunchedEffect(noticeCount) {
        if (noticeCount > 0) {
            showNotice = true
            delay(900)
            showNotice = false
        }
    }
    fun toggleStopAtEnd() {
        val enabled = !session.autoPause.value
        session.setAutoPause(enabled)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        notice = if (enabled) tr("Stop at end of line: on") else tr("Stop at end of line: off")
        noticeCount++
    }

    // double-tap jumps on the video's edges
    val videoScope = rememberCoroutineScope()
    var pendingVideoTap by remember { mutableStateOf<Job?>(null) }
    var pendingZone by remember { mutableIntStateOf(0) }
    var jumpZone by remember { mutableIntStateOf(0) }
    var lastJumpTap by remember { mutableStateOf(0L) }
    var jumpTotal by remember { mutableIntStateOf(0) }
    var jumpShown by remember { mutableIntStateOf(0) }
    // what the pill displays; only changed by a jump so the fade-out keeps showing the last one
    var jumpLabelZone by remember { mutableIntStateOf(0) }
    var jumpLabelTotal by remember { mutableIntStateOf(0) }
    var jumpLabelVisible by remember { mutableStateOf(false) }
    LaunchedEffect(jumpShown) {
        if (jumpShown > 0) {
            delay(JUMP_CONTINUE_MS)
            jumpLabelVisible = false
            jumpZone = 0
            jumpTotal = 0
        }
    }
    fun jump(direction: Int) {
        jumpTotal += JUMP_SECONDS
        jumpLabelZone = direction
        jumpLabelTotal = jumpTotal
        jumpLabelVisible = true
        val target = session.position.value + direction * JUMP_SECONDS
        val maxTime = session.duration.value.takeIf { it > 0 } ?: Double.MAX_VALUE
        session.seekTo(target.coerceIn(0.0, maxTime))
        jumpShown++
    }
    /** A tap on the video's left edge (-1), middle (0) or right edge (1). */
    fun tap(zone: Int) {
        currentDismiss?.let {
            it()
            return
        }
        val now = SystemClock.uptimeMillis()
        val pending = pendingVideoTap
        when {
            // the middle, as on the panel: play/pause after a short wait, and a second tap within
            // it is stop at the end of every line
            lineGestures && zone == 0 -> if (pending != null && pending.isActive && pendingZone == 0) {
                pending.cancel()
                toggleStopAtEnd()
            } else {
                pending?.cancel()
                pendingZone = 0
                pendingVideoTap = videoScope.launch {
                    delay(PANEL_DOUBLE_TAP_MS)
                    session.togglePause()
                }
            }
            // middle: instant play/pause. Edges: double tap = jump ±5s (more taps stack);
            // a single edge tap still plays/pauses after a short wait.
            zone == 0 -> {
                pending?.cancel()
                session.togglePause()
            }
            zone == jumpZone && now - lastJumpTap < JUMP_CONTINUE_MS -> {
                lastJumpTap = now
                jump(zone)
            }
            pending != null && pending.isActive && pendingZone == zone -> {
                pending.cancel()
                jumpZone = zone
                lastJumpTap = now
                jumpTotal = 0
                jump(zone)
            }
            else -> {
                pending?.cancel()
                pendingZone = zone
                pendingVideoTap = videoScope.launch {
                    delay(VIDEO_DOUBLE_TAP_MS)
                    session.togglePause()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            session.detach()
            mpvView?.destroy()
        }
    }

    val rounded = LocalRoundedCorners.current
    val cardRadius = LocalCardRadius.current
    val maskColor = MaterialTheme.colorScheme.background
    BoxWithConstraints(
        modifier
            .clip(if (rounded) RoundedCornerShape(cardRadius) else RectangleShape)
            .background(Color.Black),
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val heightPx = with(LocalDensity.current) { maxHeight.toPx() }
        val rightMargin = surfaceWidth?.let { 1.0 - widthPx / with(LocalDensity.current) { it.toPx() } }?.coerceAtLeast(0.0) ?: 0.0
        SideEffect { mpvView?.setRightMargin(rightMargin) }
        AndroidView(
            modifier = if (surfaceWidth != null) {
                Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true).width(surfaceWidth)
            } else {
                Modifier.fillMaxSize()
            },
            factory = { ctx ->
                MpvView(ctx).also { view ->
                    view.keepScreenOn = true
                    // paused for the first load, until the screen starts it; rotating plays on as before
                    view.initialize(startPosition, session.fill.value, audioLanguages, paused = !session.started)
                    session.attach(view)
                    view.playFile(source)
                    mpvView = view
                }
            },
        )
        if (rounded) {
            // SurfaceView ignores Compose clipping, so paint the corners over it instead
            Canvas(Modifier.fillMaxSize()) {
                val radius = CornerRadius(cardRadius.toPx())
                val right = if (roundRight) radius else CornerRadius.Zero
                val corners = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, size.width, size.height))
                    addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius, right, right, radius))
                }
                drawPath(corners, maskColor)
            }
        }

        // gesture layer above the video surface
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // pinch out = fill, pinch in = fit. Runs in the Initial pass so a second finger
                    // cancels the scrub/tap the first finger started. Letting go ends a hold.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var zoom = 1f
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                zoom *= event.calculateZoom()
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        currentOnHold(false)
                        val fill = when {
                            zoom > 1.12f -> true
                            zoom < 0.9f -> false
                            else -> null
                        }
                        if (fill != null && fill != session.fill.value) {
                            session.setFill(fill)
                            notice = if (fill) tr("Fill") else tr("Fit")
                            noticeCount++
                        }
                    }
                }
                .pointerInput(lineGestures) {
                    // without a hold to report, a long press still counts as a tap
                    val onLongPress: ((Offset) -> Unit)? = if (lineGestures) {
                        { currentOnHold(true) }
                    } else null
                    detectTapGestures(onLongPress = onLongPress, onTap = { offset ->
                        tap(
                            when {
                                offset.x < widthPx * EDGE_ZONE -> -1
                                offset.x > widthPx * (1 - EDGE_ZONE) -> 1
                                else -> 0
                            },
                        )
                    })
                }
                .pointerInput(widthPx, heightPx, lineGestures) {
                    if (lineGestures) {
                        // a line at a time, as on the panel
                        val swipeThreshold = 56.dp.toPx()
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                total += amount
                            },
                            onDragEnd = {
                                if (abs(total) > swipeThreshold) {
                                    if (total < 0) session.nextLine() else session.previousLine()
                                }
                            },
                        )
                        return@pointerInput
                    }
                    // horizontal movement scrubs; moving away vertically from where the drag
                    // started speeds it up (applies to movement from then on, so you can slow back down)
                    var start = 0.0
                    var target = 0.0
                    var startY = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            start = session.position.value
                            target = start
                            startY = offset.y
                            scrubOffset = 0.0
                            scrubSpeed = 1.0
                            scrubTarget = start
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            val distance = (abs(change.position.y - startY) / (heightPx * 0.45f)).coerceIn(0f, 1f)
                            scrubSpeed = 1.0 + (SCRUB_MAX_SPEED - 1.0) * distance * distance
                            val maxTime = session.duration.value.takeIf { it > 0 } ?: Double.MAX_VALUE
                            target = (target + amount.x / widthPx * SCRUB_SECONDS_PER_WIDTH * scrubSpeed).coerceIn(0.0, maxTime)
                            scrubOffset = target - start
                            scrubTarget = target
                        },
                        onDragEnd = {
                            scrubTarget?.let(session::seekTo)
                            scrubTarget = null
                        },
                        onDragCancel = { scrubTarget = null },
                    )
                },
        )

        // seek bar: a thin rounded line along the bottom, as on desktop, hidden while playing. While
        // paused it can be tapped or dragged (via an invisible touch strip above it); it fattens while held. Held
        // sideways, line and strip sit above the system's swipes at the screen's edge, since a drag
        // that starts in there and drifts upwards is taken for going home ("swipe up again").
        // Drawn under the line over the video, so a tap on its words is theirs, not the strip's.
        AnimatedVisibility(
            visible = !loading && (paused || scrubTarget != null),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomStart),
        ) {
            val shown = scrubTarget ?: position
            val fraction = if (duration > 0) (shown / duration).toFloat().coerceIn(0f, 1f) else 0f
            var held by remember { mutableStateOf(false) }
            val barHeight by animateDpAsState(if (held) 6.dp else 3.dp, label = "seekBarHeight")
            // the line is held in from the sides so a finger can reach either end; a touch past an end is that end
            val sidePx = with(LocalDensity.current) { SEEK_SIDE.toPx() }
            fun timeAt(x: Float) = ((x - sidePx) / (widthPx - 2 * sidePx)).coerceIn(0f, 1f) * session.duration.value
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = bottomClear)
                    .height(32.dp)
                    // held sideways, the strip reaches the edges the system's back swipe comes from
                    .systemGestureExclusion()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            held = true
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                            held = false
                        }
                    }
                    .pointerInput(widthPx) {
                        detectTapGestures(onTap = { offset -> session.seekTo(timeAt(offset.x)) })
                    }
                    .pointerInput(widthPx) {
                        var start = 0.0
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                start = session.position.value
                                scrubSpeed = 1.0
                                scrubTarget = timeAt(offset.x)
                                scrubOffset = scrubTarget!! - start
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                scrubTarget = timeAt(change.position.x)
                                scrubOffset = scrubTarget!! - start
                            },
                            onDragEnd = {
                                scrubTarget?.let(session::seekTo)
                                scrubTarget = null
                            },
                            onDragCancel = { scrubTarget = null },
                        )
                    },
                contentAlignment = Alignment.BottomStart,
            ) {
                Box(Modifier.padding(horizontal = SEEK_SIDE).fillMaxWidth().height(barHeight).background(Color.White.copy(alpha = 0.28f), CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
            }
        }

        // fades in and out with the panel; the last overlay is kept for the fade out
        val lastOverlay = remember { mutableStateOf(overlay) }
        SideEffect { if (overlay != null) lastOverlay.value = overlay }
        AnimatedVisibility(overlay != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.matchParentSize()) {
            Box(Modifier.fillMaxSize()) { (overlay ?: lastOverlay.value)?.invoke(this) { tap(0) } }
        }

        // end of episode: offer the next one in the folder
        AnimatedVisibility(
            visible = ended && onNextEpisode != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(OVER_VIDEO)
                    .clickable { onNextEpisode?.invoke() }
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(tr("Next episode") + "  ▶", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(
                    nextEpisodeName.orEmpty(),
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // ±seconds indicator on the tapped edge
        AnimatedVisibility(
            visible = jumpLabelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(if (jumpLabelZone < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 28.dp),
        ) {
            Text(
                if (jumpLabelZone < 0) "« −${jumpLabelTotal}s" else "+${jumpLabelTotal}s »",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.videoPill(),
            )
        }

        // fill/fit or stop-at-end notice
        AnimatedVisibility(showNotice, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Text(
                notice,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.videoPill(),
            )
        }

        // a media server's own picture of where the scrub is
        val preview = scrubPreview(previews, scrubTarget)
        if (preview != null) {
            val previewWidth = 160.dp
            val side = with(LocalDensity.current) { SEEK_SIDE.toPx() }
            val x = side + (scrubTarget!! / duration.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f) * (widthPx - 2 * side)
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.BottomStart)
                    .offset { IntOffset((x - previewWidth.toPx() / 2).coerceIn(side, widthPx - side - previewWidth.toPx()).toInt(), 0) }
                    .padding(bottom = 48.dp + bottomClear)
                    .width(previewWidth)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
            )
        }

        // scrub bubble
        scrubTarget?.let { target ->
            val sign = if (scrubOffset >= 0) "+" else "−"
            val speed = if (scrubSpeed >= 1.5) "   ×${scrubSpeed.toInt()}" else ""
            Text(
                "${formatTime(target)}   $sign${formatTime(abs(scrubOffset))}$speed",
                color = Color.White,
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.Center).videoPill(),
            )
        }

        // paused: close, time and options
        AnimatedVisibility(!loading && paused && scrubTarget == null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Text(
                    "${formatTime(position)} / ${formatTime(duration)}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = SEEK_SIDE, bottom = 16.dp + bottomClear)
                        .background(OVER_VIDEO, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                VideoButton(onBack, Modifier.align(Alignment.TopStart)) { CloseIcon(Color.White, diameter = 13.dp) }
                VideoButton({ showOptions = true }, Modifier.align(Alignment.TopEnd)) { SettingsCog(Color.White, diameter = 19.dp) }
            }
        }
        val app = LocalContext.current.applicationContext as App
        LinedUpNote(app, session, Modifier.align(Alignment.TopCenter).padding(top = 52.dp))
        if (showOptions) PlayerOptions(session, video, timingScope, onDismiss = { showOptions = false })

    }
}

/** The shade behind everything drawn over the video: buttons, the time, notices. */
private val OVER_VIDEO = Color(0x80000000)

/** How far the seek line, and the time over its start, are held in from each side of the video. */
private val SEEK_SIDE = 24.dp

/** How far the buttons and the time sit in from the video's edges. */
private val VIDEO_INSET = 12.dp

/** A round button over the video, the same size whatever it holds. */
@Composable
private fun VideoButton(onClick: () -> Unit, modifier: Modifier, icon: @Composable () -> Unit) {
    Box(
        modifier.padding(VIDEO_INSET).size(40.dp).clip(CircleShape).background(OVER_VIDEO).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** A short notice over the video, in the shade the buttons use. */
private fun Modifier.videoPill() =
    background(OVER_VIDEO, RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp)

/**
 * The line over the video while the panel is off screen, as subtitles: a tapped word (or a
 * selection dragged across) opens its [lookup] above the line, in the room up to the buttons along
 * the top, and holding the line (or the video) shows it in the peek language while [peeking]. A tap
 * beside the words is a tap on the video. It shows while it's spoken, while paused, and while held
 * or looked up. It keeps one height, paused or not: level with the time, above the seek line
 * (which reaches [bottomClear] up), so the controls coming and going don't move it.
 */
@Composable
private fun BoxScope.LineOverVideo(
    app: App,
    words: LineWords?,
    vocabulary: PhoneVocabulary,
    session: PlayerSession,
    textSize: Float,
    /** No peek language is set, so no translation was picked. */
    peekOff: Boolean,
    peeking: Boolean,
    onHold: (Boolean) -> Unit,
    lookup: ActiveLookup?,
    saveAction: @Composable (TermEntry, Boolean, Boolean) -> Unit,
    hasDictionaries: Boolean,
    dictionarySetup: String?,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    onTapVideo: () -> Unit,
    bottomClear: Dp,
) {
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val lineActive by session.lineActive.collectAsState()
    val linesRead by session.linesRead.collectAsState()
    val paused by session.paused.collectAsState()
    val tapVideo by rememberUpdatedState(onTapVideo)
    val cue = remember(primary, lineIndex, linesRead) { primary?.cues?.getOrNull(lineIndex) }
    val shown = cue != null && cue.text.isNotEmpty() && (lineActive || paused || peeking || lookup != null)
    // a hold on the line can't be let go of once the line is gone
    LaunchedEffect(shown) { if (!shown) onHold(false) }

    Column(
        Modifier.matchParentSize().padding(start = 20.dp, top = 56.dp, end = 20.dp, bottom = 16.dp + bottomClear),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (lookup != null) {
            // a Surface keeps taps in it from reaching the video
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 8.dp,
                modifier = Modifier.weight(1f, fill = false).sizeIn(maxWidth = 460.dp, maxHeight = 360.dp),
            ) {
                PhoneLookup(
                    app, lookup, words?.takeIf { it.text == lookup.text }, vocabulary, hasDictionaries, dictionarySetup,
                    translation = lookupTranslation(secondary, cue),
                    modifier = Modifier.animateContentSize(alignment = Alignment.BottomCenter),
                    overVideo = true,
                    action = saveAction,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        if (shown && cue != null) {
            val translation = secondary?.translationFor(cue.start, cue.end)
            val shadow = Shadow(Color.Black, Offset(0f, 2f), blurRadius = 6f)
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x99000000))
                    .pointerInput(onHold) {
                        // observe (without consuming) so it also lets go of holds that began on the
                        // words, even if they're swapped out by a new line mid-hold
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                            onHold(false)
                        }
                    }
                    .pointerInput(onHold) { detectTapGestures(onLongPress = { onHold(true) }, onTap = { tapVideo() }) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .heightIn(min = with(LocalDensity.current) { textSize.sp.toDp() * 1.3f }),
                contentAlignment = Alignment.Center,
            ) {
                val highlight = lookup?.takeIf { it.lineIndex == lineIndex && it.result != null && it.result.matchLength > 0 }
                    ?.let { it.start until it.start + it.result!!.matchLength }
                // while peeking, the line stays laid out (invisible) under the translation, and the
                // backing grows to fit whichever is bigger
                val japaneseAlpha by animateFloatAsState(if (peeking) 0f else 1f, label = "japaneseAlpha")
                TappableText(
                    text = cue.text,
                    highlight = highlight,
                    wordStyles = phoneSpans(words?.takeIf { it.text == cue.text }, vocabulary, lineActive, overVideo = true),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = textSize.sp,
                        lineHeight = 1.3.em,
                        textAlign = TextAlign.Center,
                        color = Color.White,
                        shadow = shadow,
                    ),
                    snapSpaces = false,
                    onTap = { onLookup(lineIndex, cue.text, it) },
                    onHold = onHold,
                    onSelect = { start, end -> onSelect(lineIndex, cue.text, start, end) },
                    onTapOutside = { tapVideo() },
                    modifier = Modifier.graphicsLayer { alpha = japaneseAlpha },
                )
                if (peeking) {
                    BasicText(
                        translation ?: when {
                            secondary != null -> tr("Nothing here in your peek language")
                            peekOff -> PEEK_OFF
                            else -> tr("No subtitles in your peek language")
                        },
                        style = MaterialTheme.typography.titleLarge.copy(
                            color = if (translation != null) Color.White else Color.White.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center,
                            shadow = shadow,
                        ),
                        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 22.sp, stepSize = 1.sp),
                    )
                }
            }
        }
    }
}

/** Shown on a held line when no peek language is set (a track can still be picked under ⚙). */
private val PEEK_OFF: String get() = tr("Peeking is off. Choose a peek language in Settings, or a translation track under ⚙ (while paused).")

/** Sense matching uses English text. A manually chosen translation can override the peek language. */
@Composable
private fun lookupTranslation(secondary: SubtitleTrack?, cue: Cue?): String? {
    val english = remember(secondary) { secondary?.takeIf(SubtitleFiles::isEnglish) }
    return cue?.let { english?.translationFor(it.start, it.end) }
}

/**
 * The study side: the current line at the top, definitions right below.
 * Swipe anywhere for previous/next line, hold anywhere to peek at the English, tap to play/pause.
 */
@Composable
private fun StudyPanel(
    app: App,
    session: PlayerSession,
    status: String?,
    words: LineWords?,
    vocabulary: PhoneVocabulary,
    lookup: ActiveLookup?,
    saveAction: @Composable (TermEntry, Boolean, Boolean) -> Unit,
    hasDictionaries: Boolean,
    dictionarySetup: String?,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    modifier: Modifier,
) {
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val lineActive by session.lineActive.collectAsState()
    val linesRead by session.linesRead.collectAsState()

    val swipeThreshold = with(LocalDensity.current) { 56.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    var peeking by remember { mutableStateOf(false) }
    val onHold: (Boolean) -> Unit = remember(haptics) {
        { hold ->
            if (hold && !peeking) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            peeking = hold
        }
    }

    // brief "Stop at end: on/off" notice after a double tap; the text stays while it fades
    val autoPause by session.autoPause.collectAsState()
    var notice by remember { mutableStateOf("") }
    var showNotice by remember { mutableStateOf(false) }
    var noticeCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(noticeCount) {
        if (noticeCount > 0) {
            showNotice = true
            delay(1200)
            showNotice = false
        }
    }
    val panelScope = rememberCoroutineScope()
    var pendingPanelTap by remember { mutableStateOf<Job?>(null) }
    fun toggleStopAtEnd() {
        val enabled = !autoPause
        session.setAutoPause(enabled)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        notice = if (enabled) tr("Stop at end of line: on") else tr("Stop at end of line: off")
        noticeCount++
    }

    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            total += amount
                        },
                        onDragEnd = {
                            if (abs(total) > swipeThreshold) {
                                if (total < 0) session.nextLine() else session.previousLine()
                            }
                        },
                    )
                }
                .pointerInput(onHold) {
                    // observe (without consuming) so it also sees holds that started on the text,
                    // even if that text is swapped out by a new line mid-hold
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                        onHold(false)
                    }
                }
                .pointerInput(onHold) {
                    detectTapGestures(
                        onLongPress = { onHold(true) },
                        // single tap = play/pause after a short wait; a second tap within it = stop-at-end.
                        // (shorter than Android's 300ms double-tap timeout so pausing stays snappy)
                        onTap = {
                            val pending = pendingPanelTap
                            if (pending != null && pending.isActive) {
                                pending.cancel()
                                pendingPanelTap = null
                                toggleStopAtEnd()
                            } else {
                                pendingPanelTap = panelScope.launch {
                                    delay(PANEL_DOUBLE_TAP_MS)
                                    session.togglePause()
                                }
                            }
                        },
                    )
                },
        ) {
            val maxLineHeight = maxHeight * 0.4f
            Column(Modifier.fillMaxSize()) {
                CurrentLine(
                    track = primary,
                    words = words,
                    vocabulary = vocabulary,
                    secondary = secondary,
                    lineIndex = lineIndex,
                    lineActive = lineActive,
                    linesRead = linesRead,
                    status = status,
                    lookup = lookup,
                    textSize = app.prefs.subtitleSize,
                    peeking = peeking,
                    peekOff = app.prefs.peekLanguage == null,
                    onHold = onHold,
                    onCharTap = onLookup,
                    onSelect = onSelect,
                    onTapOutside = session::togglePause,
                    modifier = Modifier.fillMaxWidth().heightIn(max = maxLineHeight),
                )
                HorizontalDivider()
                val cue = primary?.cues?.getOrNull(lineIndex)
                PhoneLookup(
                    app, lookup, words, vocabulary, hasDictionaries, dictionarySetup,
                    translation = lookupTranslation(secondary, cue),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    action = saveAction,
                )
            }

            // the stop-at-end notice, or what adding a card is doing; the last one stays while it fades
            val ankiStatus by app.anki.status.collectAsState()
            val lastAnki = remember { object { var status: AnkiCards.Status? = null } }
            when {
                showNotice -> lastAnki.status = null
                ankiStatus != null -> lastAnki.status = ankiStatus
            }
            AnimatedVisibility(
                visible = showNotice || ankiStatus != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).zIndex(2f),
            ) {
                val scheme = MaterialTheme.colorScheme
                // read here, so the text follows a change while it's up
                val anki = if (showNotice) null else ankiStatus ?: lastAnki.status
                Text(
                    anki?.message ?: notice,
                    color = if (anki is AnkiCards.Status.Failed) scheme.error else scheme.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .background(scheme.surfaceVariant, RoundedCornerShape(10.dp))
                        .border(1.dp, scheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun CurrentLine(
    words: LineWords?,
    vocabulary: PhoneVocabulary,
    track: SubtitleTrack?,
    secondary: SubtitleTrack?,
    lineIndex: Int,
    lineActive: Boolean,
    /** Goes up as picture lines are read, whose text (and translation) then needs showing. */
    linesRead: Int,
    status: String?,
    lookup: ActiveLookup?,
    textSize: Float,
    peeking: Boolean,
    /** No peek language is set, so no translation was picked. */
    peekOff: Boolean,
    onHold: (Boolean) -> Unit,
    onCharTap: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    onTapOutside: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier.background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        if (track == null || track.cues.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(status ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            return@Box
        }

        AnimatedContent(
            targetState = lineIndex,
            transitionSpec = {
                val forward = targetState >= initialState
                (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { if (forward) -it / 3 else it / 3 } + fadeOut())
            },
            label = "line",
        ) { index ->
            val cue = remember(track, index, linesRead) { track.cues.getOrNull(index) }
            val lineHeight = with(LocalDensity.current) { textSize.sp.toDp() * 1.35f }
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = lineHeight),
                contentAlignment = Alignment.Center,
            ) {
                if (cue == null) {
                    Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Box
                }
                val highlight = lookup?.takeIf { it.lineIndex == index && it.result != null && it.result.matchLength > 0 }
                    ?.let { it.start until it.start + it.result!!.matchLength }
                // Keep the subtitle laid out during a peek so the touch target stays in place.
                val japaneseAlpha by animateFloatAsState(if (peeking) 0f else 1f, label = "japaneseAlpha")
                TappableText(
                    text = cue.text,
                    highlight = highlight,
                    wordStyles = phoneSpans(words?.takeIf { it.text == cue.text }, vocabulary, lineActive),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = textSize.sp,
                        lineHeight = 1.35.em,
                        textAlign = TextAlign.Center,
                        color = if (lineActive) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                        },
                    ),
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = textSize.sp, stepSize = 1.sp),
                    onTap = { onCharTap(index, cue.text, it) },
                    onHold = onHold,
                    onSelect = { start, end -> onSelect(index, cue.text, start, end) },
                    onTapOutside = onTapOutside,
                    modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = japaneseAlpha },
                )
                // A hidden translation can wrap even when the subtitle fits on one line.
                if (peeking || japaneseAlpha < 1f) {
                    val translation = secondary?.translationFor(cue.start, cue.end)
                    val english = translation ?: when {
                        secondary != null -> tr("Nothing here in your peek language.")
                        peekOff -> PEEK_OFF
                        else -> tr("No subtitles in your peek language. Pick a translation track under ⚙ (while paused).")
                    }
                    BasicText(
                        english,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            color = if (translation != null) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                            lineHeight = 1.3.em,
                        ),
                        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 20.sp, stepSize = 1.sp),
                        modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - japaneseAlpha },
                    )
                }
            }
        }

    }
}

/** Per-video options, opened from the cog while paused. */
@Composable
private fun PlayerOptions(session: PlayerSession, playerVideo: PlayerVideo, timingScope: CoroutineScope, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as App
    val files = subtitleFileChoices(app, session, playerVideo, timingScope)
    val lineUps = timingChoices(app, session, playerVideo, timingScope)
    val known = rememberComprehensionDeck(app)
    val video = remember(session) { LibraryFile(android.net.Uri.parse(session.videoUri), session.videoName, false) }
    val audioTracks by session.audioTracks.collectAsState()
    val audioTrack by session.audioTrack.collectAsState()
    val tracks by session.tracks.collectAsState()
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val offset by session.offset.collectAsState()
    val fill by session.fill.collectAsState()
    val autoPause by session.autoPause.collectAsState()
    val landscapeLock by session.landscapeLock.collectAsState()

    // on its side the phone is short, so the card goes wide enough for two columns
    val configuration = LocalConfiguration.current
    val sideways = configuration.screenWidthDp > configuration.screenHeightDp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Keep the Android window at a constant size. Only the centred card should
        // resize as sections open, without a WindowManager relayout on every frame.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.widthIn(max = if (sideways) 760.dp else 480.dp).fillMaxWidth(if (sideways) 0.9f else 0.92f),
            ) {
                PlayerOptionsCard(
                    fill = fill,
                    onFill = session::setFill,
                    audioTracks = audioTracks,
                    audioTrack = audioTrack,
                    onAudio = session::selectAudio,
                    tracks = tracks,
                    primary = primary,
                    secondary = secondary,
                    onPrimary = session::selectPrimary,
                    onSecondary = session::selectSecondary,
                    offset = offset,
                    onOffset = session::setOffset,
                    autoPause = autoPause,
                    onAutoPause = session::setAutoPause,
                    landscapeLock = landscapeLock,
                    onLandscapeLock = session::setLandscapeLock,
                    onDone = onDismiss,
                    warning = { LocalAnkiWarning.current?.let { AnkiBanner(it) } },
                    studyScore = { track ->
                        rememberEpisodeScore(app, known, video, emptyList(), track)?.percent?.let { tr("{0}% known", it) }
                    },
                    files = files,
                    lineUps = lineUps,
                )
            }
        }
    }
}

/** The same save action in the study panel and over the video. */
private fun cardAction(
    app: App,
    session: PlayerSession,
    lookup: ActiveLookup?,
    pinLookup: () -> Unit,
): @Composable (TermEntry, Boolean, Boolean) -> Unit = action@{ entry, simple, inDeck ->
    if (lookup == null || !app.prefs.ankiEnabled) return@action
    val word = minedWord(session, lookup, entry) ?: return@action
    val added = app.anki.isAdded(word)
    key(word) {
        SaveCardButton(simple, inDeck, added, app.anki.isPending(word)) {
            if (app.anki.isPending(word)) return@SaveCardButton
            pinLookup()
            session.pause()
            if (added) app.anki.remove(word) else addCard(app, session, word)
        }
    }
}

/** The looked-up [entry] in its line, with the line's times in the video's clock. */
private fun minedWord(session: PlayerSession, lookup: ActiveLookup, entry: TermEntry): MinedWord? {
    val cue = session.primary.value?.cues?.getOrNull(lookup.lineIndex)?.takeIf { it.text == lookup.text } ?: return null
    val offset = session.offset.value
    return MinedWord(
        sentence = cue.text,
        wordStart = lookup.start,
        wordLength = entry.sourceLength,
        entry = entry,
        translation = session.secondary.value?.translationFor(cue.start, cue.end),
        videoName = session.title,
        start = cue.start + offset,
        end = cue.end + offset,
    )
}

private fun addCard(app: App, session: PlayerSession, word: MinedWord) {
    val audioTrack = runCatching { MPVLib.getPropertyString("aid")?.toIntOrNull() }.getOrNull()
    val media = PhoneCardMedia(app, app.prefs, session.source, audioTrack, session.audioTracks.value.size, app.anki.mediaDir)
    app.anki.add(word, media)
}

/**
 * The server's picture of [target] seconds in, asked for as the scrub passes each couple of
 * seconds; the last one stays up until the next comes. Null without previews or a picture.
 */
@Composable
private fun scrubPreview(previews: ServerPreviewSource?, target: Double?): Bitmap? {
    var picture by remember(previews) { mutableStateOf<Bitmap?>(null) }
    val step = target?.let { (it / PREVIEW_STEP).toInt() }
    LaunchedEffect(previews, step) {
        if (previews == null || step == null) {
            picture = null
            return@LaunchedEffect
        }
        picture = withContext(Dispatchers.IO) { runCatching { previews.picture(step * PREVIEW_STEP, 320) }.getOrNull() } ?: picture
    }
    return if (target == null) null else picture
}

/** Seconds of the video that share one preview picture while scrubbing. */
private const val PREVIEW_STEP = 2.0
