@file:OptIn(ExperimentalComposeUiApi::class)

package app.mizune.desktop

import app.mizune.ui.tr
import app.mizune.ui.displayMessage
import app.mizune.ui.SubtitleSources
import app.mizune.ui.UseSubtitleSourceDialog
import app.mizune.ui.Scrollbar
import app.mizune.ui.SubtitleLookup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import app.mizune.anki.MinedWord
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryLookup
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.PlainWords
import app.mizune.dictionary.TermEntry
import app.mizune.library.formatTime
import app.mizune.servers.Opening
import app.mizune.servers.SubtitleProblem
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.SubtitleFiles
import app.mizune.ui.trackDetail
import app.mizune.ui.trackTitle
import app.mizune.ui.audioTitle
import app.mizune.ui.FullscreenIcon
import app.mizune.ui.FrameIcon
import app.mizune.ui.FillIcon
import app.mizune.ui.PanelIcon
import app.mizune.ui.LookupLayoutIcon
import app.mizune.ui.QuietArea
import app.mizune.ui.Scrubber
import app.mizune.ui.LineSkipIcon
import app.mizune.ui.LoadingCover
import app.mizune.ui.LineStopIcon
import app.mizune.ui.ReplayIcon
import app.mizune.ui.VolumeIcon
import app.mizune.subs.translationFor
import app.mizune.ui.ActiveLookup
import app.mizune.ui.AnkiStatusText
import app.mizune.ui.DictionaryPanel
import app.mizune.ui.TappableText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.awt.Cursor
import app.mizune.ui.timingStatus
import app.mizune.ui.timingTitle
import app.mizune.ui.MenuSection
import app.mizune.ui.MenuGroup
import app.mizune.ui.MenuToggle
import app.mizune.ui.MenuToggles
import app.mizune.ui.MenuFold
import app.mizune.ui.MenuFoldBody
import app.mizune.ui.MenuNote
import app.mizune.ui.MenuChoice
import app.mizune.ui.MenuDisclosure

/** Keyboard actions the window forwards to the player. */
class PlayerKeys {
    var peeking by mutableStateOf(false)
    /** The source picker owns the keyboard, including when adding a source. */
    var sourcePickerOpen by mutableStateOf(false)
    /** Whether the player's controls are showing; the traffic lights come and go with them. */
    var chromeVisible by mutableStateOf(true)
    var onToggleFullscreen: () -> Unit = {}
    /** Whether the window is in full screen, so the button offers the way back out. */
    var fullscreen by mutableStateOf(false)
    /** Makes an Anki card of the word looked up first, when cards are turned on. */
    var onAddCard: () -> Unit = {}
    /** Looks up the next word of the line, or with false the one before. */
    var onStepWord: (forward: Boolean) -> Unit = {}
    /** Opens the next episode, while the end-of-video prompt offers one. */
    var onPlayNext: (() -> Unit)? = null
    /** Closes what's open over the video (a word's lookup), if anything is: Esc does this first. */
    var onDismiss: (() -> Unit)? = null
    /** A key moves to a line: a word's lookup over the video closes, leaving playback to the key. */
    var onLineKey: () -> Unit = {}
    /** What a key just changed, said briefly over the video. */
    var notice by mutableStateOf<Notice?>(null)
    /** Takes every key while the first-play tutorial is up, so none reaches the player. */
    var onTutorialKey: ((Key) -> Unit)? = null
}

/** A [PlayerKeys.notice]. Each is its own object, so saying the same thing twice shows it again. */
class Notice(val text: String)

internal val noDictionariesMessage: String get() = tr("No dictionaries yet. Download or import a dictionary in Settings › Dictionaries.")

internal val NO_SUBTITLES: String get() = tr("No text subtitles found for this video.")

private data class SelectedWord(val line: Int, val text: String, val start: Int, val length: Int = Int.MAX_VALUE)

@Composable
internal fun PlayerScreen(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    onBack: () -> Unit,
    onOpenVideo: (Video) -> Unit,
    deckWords: DeckWords? = rememberDeckWords(app, session),
) {
    val settings = app.settings
    val scope = rememberCoroutineScope()

    // A dialog launched from Tracks must outlive the auto-hiding playback controls.
    if (keys.sourcePickerOpen) {
        DisposableEffect(keys) { onDispose { keys.sourcePickerOpen = false } }
        val query = remember(session) { videoQuery(app, session.video, session.duration.value) }
        UseSubtitleSourceDialog(
            app.subtitleSources, query, session, DesktopSignInViews,
            selectionScope = scope,
            reference = syncReference(app, session),
            studyLanguage = settings.targetLanguage,
            translationLanguage = settings.peekLanguage,
            onTrack = session::addChosen,
            onDismiss = { keys.sourcePickerOpen = false },
        )
    }

    var next by remember { mutableStateOf<Video?>(null) }
    LaunchedEffect(session) { next = withContext(Dispatchers.IO) { runCatching { nextVideo(app, session.video) }.getOrNull() } }

    var subtitleStatus by remember { mutableStateOf<String?>(tr("Reading subtitles…")) }
    // the text tracks, read or not; picture tracks come in later
    var subtitlesRead by remember { mutableStateOf(false) }
    // shown in the panel header when a video's picture subtitles couldn't be opened
    var readingNote by remember { mutableStateOf<String?>(null) }
    var waitingForModels by remember(session) { mutableStateOf(emptyList<SubtitleTrack>()) }
    var dismissedModels by remember(session) { mutableStateOf(false) }
    PictureDownloads(
        app, session, waitingForModels, dismissedModels,
        onDismiss = { dismissedModels = true },
        onFailure = { keys.notice = Notice(tr("Download failed")) },
    ) { installed ->
        val current = session.tracks.value
        val ready = installed.filterNot { it.coveredByText(current) }
        if (ready.isNotEmpty()) {
            waitingForModels = waitingForModels - ready.toSet()
            session.setTracks(current + ready)
            subtitleStatus = null
        }
    }
    val opening by session.opening.collectAsState()
    val refusal = (opening as? Opening.Failed)?.displayMessage()
    // The video shows a playback refusal even when a subtitle file is added afterwards.
    val panelStatus = if (refusal == null) subtitleStatus ?: NO_SUBTITLES else null
    LaunchedEffect(session) {
        val opened = session.opening.first { it !is Opening.Waiting }
        if (opened is Opening.Failed) return@LaunchedEffect
        val playback = (opened as Opening.Ready).playback
        // why some of a server video's tracks are missing
        val server = (session.video as? ServerVideo)?.account?.name
        val problems = CopyOnWriteArrayList<SubtitleProblem>()
        val tracks = withContext(Dispatchers.IO) {
            runCatching { app.loadSubtitles(session.video, playback) { problems += it } }
        }
        val text = tracks.getOrElse {
            app.logError("subtitles ${session.video.key}", it)
            if (server == null) {
                subtitleStatus = tr("Couldn't read subtitles: {0}", it.message)
                subtitlesRead = true
                return@LaunchedEffect
            }
            // A failed text track on a server needn't prevent reading embedded pictures.
            if (problems.isEmpty()) problems += SubtitleProblem.of(it)
            emptyList()
        }
        session.setTracks(text)
        // a server's pictures may still be to come, so nothing is said to be missing until they've been looked for
        if (server == null) subtitleStatus = if (text.isEmpty()) NO_SUBTITLES else null
        else if (text.isNotEmpty()) subtitleStatus = null
        subtitlesRead = true

        // picture subtitles come in a moment later: their timing now, their text as they play
        val pictures = withContext(Dispatchers.IO) {
            runCatching { app.openPictureTracks(session.video, text, playback) { problems += it } }
        }
        pictures.onSuccess { list ->
            val (ready, waiting) = list.partition { app.ocrModels.ready(it) && !it.coveredByText(session.tracks.value) }
            waitingForModels = waiting
            if (ready.isEmpty()) return@onSuccess
            // Files may have been added or removed while the picture tracks were being read.
            session.setTracks(session.tracks.value + ready)
            subtitleStatus = null
        }.onFailure {
            app.logError("picture subtitles ${session.video.key}", it)
            if (server == null) readingNote = tr("Couldn't read picture subtitles") else problems += SubtitleProblem.of(it)
        }
        if (server != null && playback != null) {
            val all = session.tracks.value
            val note = problems.firstOrNull()?.let { tr(it.message("{0}"), server) }
                ?: app.pictureSubtitleNote(playback, all)?.let { tr(it) }
            subtitleStatus = if (all.isEmpty()) note ?: NO_SUBTITLES else null
            // with other subtitles to show, only a missing study or peek language is worth a note
            if (all.isNotEmpty() && listOfNotNull(settings.targetLanguage, settings.peekLanguage).any { code -> all.none { SubtitleFiles.isLanguage(it, code) } }) {
                readingNote = note
            }
        }

        // Don't start a competing subtitle search while the learner chooses an OCR model.
        val study = waitingForModels.firstOrNull { SubtitleFiles.isLanguage(it, settings.targetLanguage) }
        if (study != null) {
            snapshotFlow { dismissedModels || study !in waitingForModels }.first { it }
            // Closing the dialog leaves a download running. Search only if the learner
            // skipped the download or it failed. Installed tracks are attached above.
            val model = OcrModel.forTrack(study.language)
            val status = app.ocrModels.status.first { it[model] !is OcrStatus.Downloading }
            if (status[model] == OcrStatus.Installed) return@LaunchedEffect
        }
        // none in the language studied: the subtitle sources may have some
        val before = subtitleStatus to readingNote
        findChosenSubtitles(app, session) { finding ->
            val none = session.tracks.value.isEmpty()
            when (finding) {
                is SubtitleSources.Finding.Looking -> {
                    val said = tr("Looking on {0}…", finding.source.name)
                    if (none) subtitleStatus = said else readingNote = said
                }
                is SubtitleSources.Finding.LiningUp -> {
                    val said = tr("Lining up subtitles from {0}…", finding.source.name)
                    if (none) subtitleStatus = said else readingNote = said
                }
                is SubtitleSources.Finding.Found -> {
                    subtitleStatus = null
                    readingNote = before.second
                }
                is SubtitleSources.Finding.Nothing ->
                    if (none) subtitleStatus = listOfNotNull(before.first, finding.note).joinToString(" ")
                    else readingNote = finding.note ?: before.second
            }
        }
    }

    val primary by session.primary.collectAsState()
    val pictureUp by session.player.pictureUp.collectAsState()
    val setupStatus by app.setupStatus.collectAsState()
    var hasDictionaries by remember { mutableStateOf(true) }
    val dictionaryChanges = app.dictionaryChanges
    LaunchedEffect(setupStatus, dictionaryChanges) {
        hasDictionaries = withContext(Dispatchers.IO) { app.database.dictionaries().any { it.enabled && it.termCount > 0 } }
    }

    // A dictionary installed while watching changes the results, but the learner's
    // click, keyboard choice or dragged range still identifies the word to look up.
    var selection by remember(session) { mutableStateOf<SelectedWord?>(null) }
    var lookup by remember(dictionaryChanges) { mutableStateOf<ActiveLookup?>(null) }
    // each lookup gets a generation so a slow automatic lookup can't overwrite a newer one
    var generation by remember { mutableIntStateOf(0) }

    val deck = deckWords?.highlighted
    val frequency = settings.frequencyColours
    // Reuse the same dictionary boundaries for automatic lookup, colour, hover and simple entries.
    val splitLines = remember(setupStatus, dictionaryChanges) { mutableStateMapOf<String, LineWords>() }
    fun split(text: String): LineWords? {
        if (!settings.simpleLookup && !frequency && deck == null) return null
        return splitLines[text] ?: lineWords(app, text)
    }
    fun keep(words: LineWords?) {
        if (words == null) return
        if (splitLines.size > SPLIT_LINES_KEPT) splitLines.clear()
        splitLines[words.text] = words
    }

    val styles = remember(setupStatus, dictionaryChanges, deckWords, frequency, settings.frequencyPalette) {
        SubtitleWords(splitLines, deck, settings.frequencyPalette, frequency, deckWords?.all, deckWords?.namesFor, ::keep)
    }

    // the line a transcript click is taking the video to: a seek lands just before a line, on the
    // one before it, so until it gets there the lines it passes aren't looked up
    var jumpingTo by remember { mutableIntStateOf(-1) }
    var jumpJob by remember { mutableStateOf<Job?>(null) }
    // plays from a line clicked in the transcript, with the word clicked on looked up first, so it's
    // what the card shows; clicked on nothing to look up, as punctuation, the line's word as usual
    fun playFrom(line: Int, text: String, index: Int?) {
        jumpJob?.cancel()
        val mine = ++generation
        jumpingTo = line
        jumpJob = scope.launch {
            if (index != null) {
                val (clicked, words) = withContext(Dispatchers.IO) {
                    // A click can arrive before the transcript has finished colouring this row.
                    val words = split(text)
                    val start = words?.wordAt(index)?.first ?: index
                    runCatching { SubtitleLookup(app.lookup, text).at(start) }
                        .onFailure { app.logError("lookup '$text' @$start", it) }
                        .getOrNull()?.takeIf { it.entries.isNotEmpty() }?.let { ActiveLookup(line, text, start, it) } to words
                }
                keep(words)
                if (mine == generation && clicked != null) {
                    selection = SelectedWord(line, text, clicked.start)
                    lookup = clicked
                }
            }
            // as the line buttons do, it stops at the line's end if every line stops
            session.playLine(line, stopAtEnd = settings.autoPause)
            // mpv reports the exact seek target before the first decoded frame, which
            // can fall in the previous cue. Wait for playback to advance into this cue.
            val track = session.primary.value
            val cue = track?.cues?.getOrNull(line)
            if (cue != null) withTimeoutOrNull(JUMP_WAIT_MS) {
                session.position.first { position ->
                    val offset = session.offset.value
                    position > cue.start + offset && track.indexAt(position - offset) == line
                }
                session.lineIndex.first { it == line }
            }
            jumpingTo = -1
        }
    }
    fun selectedWord(word: SelectedWord): Pair<ActiveLookup, LineWords?> {
        val (line, text, start, length) = word
        val result = runCatching {
            if (length == Int.MAX_VALUE) SubtitleLookup(app.lookup, text).at(start)
            else app.lookup.lookup(text, start, length)
        }.onFailure { app.logError("lookup '$text' @$start", it) }.getOrNull()
        // Punctuation is a finished lookup that found nothing.
        return ActiveLookup(line, text, start, result ?: LookupResult(text, start, 0, emptyList())) to split(text)
    }
    fun startLookup(line: Int, text: String, index: Int, maxLength: Int = Int.MAX_VALUE) {
        // A click anywhere in a dimmed word uses the marked span. A drag selects its own range.
        val start = if (maxLength == Int.MAX_VALUE) styles.dimmedWord(text, index)?.start ?: index else index
        if (settings.pauseOnLookup) session.pause()
        val word = SelectedWord(line, text, start, maxLength)
        selection = word
        val mine = ++generation
        // within a line the last result stays up until the next arrives, so nothing blinks out between them
        if (lookup?.lineIndex != line || lookup?.text != text) lookup = ActiveLookup(line, text, start)
        scope.launch {
            val (found, words) = withContext(Dispatchers.IO) { selectedWord(word) }
            keep(words)
            if (mine == generation) lookup = found
        }
    }

    fun automatic(index: Int, text: String): Pair<ActiveLookup, LineWords?> {
        val words = split(text)
        return autoLookup(app, index, text, words, deck, frequency) to words
    }

    val lineIndex by session.lineIndex.collectAsState()
    // the line whose word is looked up: the transcript's card shows the first line before the video
    // gets to it, so that line is looked up then too. It's read as state, as the word keys and the
    // loading cover hold on to it
    val lookedUpLine by remember(session) {
        derivedStateOf { if (settings.simpleLookup && !settings.panelHidden) lineIndex.coerceAtLeast(0) else lineIndex }
    }
    // goes up when a word looked up in another line is put away, to look the line playing up again
    var relook by remember { mutableIntStateOf(0) }
    val linesRead by session.linesRead.collectAsState()
    // a picture line's text arrives after the line does; this changes when it does
    val lineText = remember(primary, lookedUpLine, linesRead) { primary?.cues?.getOrNull(lookedUpLine)?.text }
    // with simple lookup, the next line's word looked up ahead, so the transcript has its entry
    // ready and when the video gets there it's shown at once, without waiting on the dictionary
    // If the deck arrives late, reconsider only a pick made before it arrived. A click wins.
    var awaitingDeck by remember { mutableIntStateOf(-1) }
    var ahead by remember(styles) { mutableStateOf<ActiveLookup?>(null) }
    LaunchedEffect(lineIndex, lookedUpLine, lineText, hasDictionaries, relook, jumpingTo, styles, settings.simpleLookup) {
        if (jumpingTo >= 0 && lineIndex != jumpingTo) return@LaunchedEffect
        val cue = primary?.cues?.getOrNull(lookedUpLine)?.takeIf { it.text.isNotEmpty() } ?: return@LaunchedEffect
        val selected = selection?.takeIf { it.line == lookedUpLine && it.text == cue.text }
        if (selected == null) selection = null
        val nothing = lookup?.result?.entries?.isEmpty() == true
        val deckReady = deck != null && awaitingDeck == generation
        if (lookup?.lineIndex != lookedUpLine || lookup?.text != cue.text || lookup?.result == null || nothing || deckReady) {
            val mine = ++generation
            awaitingDeck = if (selected == null && deck == null) mine else -1
            val text = cue.text
            val early = ahead?.takeIf { selected == null && it.lineIndex == lookedUpLine && it.text == text }
            if (early != null) {
                lookup = early
            } else {
                val start = selected?.start ?: DictionaryLookup.defaultLookupPositions(text).firstOrNull() ?: 0
                if (!deckReady) lookup = ActiveLookup(lookedUpLine, text, start)
                val (found, words) = withContext(Dispatchers.IO) {
                    if (selected != null) selectedWord(selected) else automatic(lookedUpLine, text)
                }
                keep(words)
                if (mine == generation) lookup = found
            }
        }
        if (splitLines[cue.text] == null) keep(withContext(Dispatchers.IO) { split(cue.text) })
        if (!settings.simpleLookup) return@LaunchedEffect
        val next = primary?.cues?.getOrNull(lookedUpLine + 1)?.takeIf { it.text.isNotEmpty() } ?: return@LaunchedEffect
        if (ahead?.let { it.lineIndex == lookedUpLine + 1 && it.text == next.text } == true) return@LaunchedEffect
        val (found, words) = withContext(Dispatchers.IO) { automatic(lookedUpLine + 1, next.text) }
        keep(words)
        ahead = found
    }

    // covered until the picture, the subtitles and the line's lookup are all in, then played
    var loading by remember { mutableStateOf(true) }
    val loadingLookup by rememberUpdatedState(lookup)
    LaunchedEffect(session) {
        // the server is waited for however long it takes, as there's nothing to play until it answers
        if (session.opening.first { it !is Opening.Waiting } is Opening.Failed) {
            loading = false
            return@LaunchedEffect
        }
        withTimeoutOrNull(LOADING_LIMIT_MS) {
            snapshotFlow {
                val cue = primary?.cues?.getOrNull(lookedUpLine)?.takeIf { it.text.isNotEmpty() }
                val looked = cue == null || loadingLookup?.let { it.lineIndex == lookedUpLine && it.result != null } == true
                pictureUp && subtitlesRead && looked
            }.first { it }
        }
        loading = false
        session.start(play = settings.playerTutorialSeen)
    }

    /** The looked-up [entry] in its line, with the line's times in the video's clock. */
    fun minedWord(entry: TermEntry): MinedWord? {
        val current = lookup ?: return null
        val cue = primary?.cues?.getOrNull(current.lineIndex)?.takeIf { it.text == current.text } ?: return null
        val offset = session.offset.value
        return MinedWord(
            sentence = cue.text,
            wordStart = current.start,
            wordLength = entry.sourceLength,
            entry = entry,
            translation = session.secondary.value?.translationFor(cue.start, cue.end),
            videoName = when (val video = session.video) {
                is LocalVideo -> app.settings.title(video.name)
                is ServerVideo -> listOfNotNull(video.item.seriesName, video.item.name).joinToString(" - ")
            },
            start = cue.start + offset,
            end = cue.end + offset,
        )
    }

    // Saving or undoing commits the current pick, even if the first deck read is still pending.
    fun keepCurrentLookup() {
        if (selection == null) selection = lookup?.let { SelectedWord(it.lineIndex, it.text, it.start) }
        awaitingDeck = -1
        generation++
    }

    fun removeCard(word: MinedWord) {
        keepCurrentLookup()
        app.anki.remove(word)
    }

    fun addCard(entry: TermEntry) {
        val word = minedWord(entry) ?: return
        val source = (session.opening.value as? Opening.Ready)?.source ?: return
        keepCurrentLookup()
        // the frame on screen, if it's from this line; otherwise one from the middle of it
        val position = session.position.value
        val frameAt = if (position in word.start..word.end) position else (word.start + word.end) / 2
        app.anki.add(word, VideoClips.ForCard(settings, source, session.player.propertyString("aid"), frameAt, app.anki.mediaDir))
    }

    // pan & scan: mpv crops to fill the area instead of letterboxing
    LaunchedEffect(settings.videoFill) {
        session.player.property("panscan", if (settings.videoFill) "1.0" else "0.0")
    }

    LaunchedEffect(settings.volume, settings.muted) {
        session.player.property("volume", settings.volume.toString())
        session.player.property("mute", if (settings.muted) "yes" else "no")
    }

    val videoHeight by session.player.videoHeight.collectAsState()
    val anime4kMode = settings.anime4kMode ?: Anime4K.modeFor(videoHeight)
    LaunchedEffect(settings.anime4kPreset, anime4kMode, settings.anime4kFast) {
        val shaders = withContext(Dispatchers.IO) {
            if (settings.anime4kPreset == Anime4K.Preset.OFF) emptyList() else Anime4K.shaders(anime4kMode, settings.anime4kFast)
        }
        session.player.setShaders(shaders)
    }

    val cardButton: (@Composable (TermEntry) -> Unit)? = if (settings.ankiEnabled) {
        { entry ->
            val word = minedWord(entry)
            // one for each word, so another's comes as it is rather than turning into it
            key(entry.expression, entry.reading) { SaveWordDot(
                added = word != null && app.anki.isAdded(word),
                enabled = word != null,
                onAdd = { addCard(entry) },
                onRemove = { word?.let(::removeCard) },
                modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
            ) }
        }
    } else null
    DuplicateCardDialog(app)

    // simple lookup: Save word for the entry shown, and the line's translation to pick its meaning by
    val simple = settings.simpleLookup
    val saveButton: (@Composable (TermEntry, Boolean) -> Unit)? = if (settings.ankiEnabled) {
        { entry, inDeck ->
            val word = minedWord(entry)
            key(entry.expression, entry.reading) { SaveWordButton(
                added = word != null && app.anki.isAdded(word),
                enabled = word != null,
                inDeck = inDeck,
                key = settings.keyMap.label(PlayerAction.AddCard),
                onAdd = { addCard(entry) },
                onRemove = { word?.let(::removeCard) },
            ) }
        }
    } else null
    // SenseMatch understands English. Follow the selected track, which can override the peek setting.
    val secondary by session.secondary.collectAsState()
    val english = remember(secondary) { secondary?.takeIf { SubtitleFiles.isLanguage(it, "en") } }
    fun translationOf(at: ActiveLookup): String? {
        val cue = primary?.cues?.getOrNull(at.lineIndex)?.takeIf { it.text == at.text } ?: return null
        return english?.translationFor(cue.start, cue.end)
    }
    // The keyboard shortcut saves the same reading as the button in the simple entry.
    val saveCurrent by rememberUpdatedState<() -> Unit> {
        val at = lookup
        val result = at?.result
        if (settings.ankiEnabled && at != null && result != null) {
            val entry = if (simple) PlainWords.plainEntry(result, translationOf(at), splitLines[at.text])?.entry
                else result.entries.firstOrNull()
            entry?.let(::addCard)
        }
    }
    DisposableEffect(keys) {
        keys.onAddCard = { saveCurrent() }
        onDispose { keys.onAddCard = {} }
    }

    val simpleEntry: @Composable (ActiveLookup, Modifier) -> Unit = { at, modifier ->
        SimpleEntry(at, translationOf(at), splitLines[at.text], hasDictionaries, setupStatus, saveButton, modifier = modifier)
    }

    // with the panel put away, a word under the pointer in the line over the video opens its entries
    // over it, until the pointer leaves them, the line changes or they're closed. If opening them
    // paused the video, closing them plays it again.
    val panelHidden = settings.panelHidden
    var popupOpen by remember { mutableStateOf(false) }
    var resumeAfterPopup by remember { mutableStateOf(false) }
    // opened from the keyboard, the entries over the video stay up with the pointer elsewhere
    var openedByKey by remember { mutableStateOf(false) }
    // the line a word key is taking them on to, where what's open over the video stays open
    var carryPopupTo by remember { mutableIntStateOf(-1) }
    LaunchedEffect(lineIndex, panelHidden) {
        if (lineIndex == carryPopupTo) {
            carryPopupTo = -1
            return@LaunchedEffect
        }
        carryPopupTo = -1
        popupOpen = false
        openedByKey = false
        resumeAfterPopup = false
    }
    // switching between simple lookup and the traditional one: over the video, the entries open stay
    // open, now as the other has them; in the panel, the traditional lookup has none open over the
    // video, so a click on it plays and pauses again
    LaunchedEffect(simple) {
        if (panelHidden) return@LaunchedEffect
        popupOpen = false
        resumeAfterPopup = false
    }
    fun openPopup() {
        if (!popupOpen) resumeAfterPopup = settings.pauseOnLookup && !session.paused.value
        popupOpen = true
    }
    // the word a key press last asked for, so that presses faster than their lookups still move on
    var stepped by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    /**
     * On from a line's last word: to the line after, with its first word looked up; or back from
     * its first word ([forward] false) to the line before, at its last. Going on, the line plays,
     * stopping at its end as ↓ would; going back, it waits paused at the line's start. What's open
     * over the video stays open.
     */
    fun stepIntoLine(target: Int, forward: Boolean) {
        val track = session.primary.value ?: return
        val cue = track.cues.getOrNull(target)?.takeIf { it.text.isNotEmpty() } ?: return
        val text = cue.text
        jumpJob?.cancel()
        val mine = ++generation
        jumpingTo = target
        jumpJob = scope.launch {
            val (found, words) = withContext(Dispatchers.IO) {
                val words = splitLines[text] ?: runCatching { lineWords(app, text) }
                    .onFailure { app.logError("split '$text'", it) }.getOrNull()
                val word = words?.step(null, 0, forward)
                val result = word?.let { start ->
                    runCatching { SubtitleLookup(app.lookup, text).at(start) }
                        .onFailure { app.logError("lookup '$text' @$start", it) }
                        .getOrNull()?.let { ActiveLookup(target, text, start, it) }
                }
                result to words
            }
            keep(words)
            // overtaken meanwhile, by a click or another key
            if (mine != generation) {
                jumpingTo = -1
                return@launch
            }
            if (found != null) {
                selection = SelectedWord(target, text, found.start)
                lookup = found
                stepped = generation to found.start
            }
            // as a word key does, over the video the word opens there (and stays, into the line); it
            // plays or waits with it open, so closing it doesn't play again
            if (settings.panelHidden || settings.simpleLookup) {
                if (!popupOpen) openedByKey = true
                popupOpen = true
                resumeAfterPopup = false
                carryPopupTo = target
            }
            if (forward) {
                session.playLine(target, stopAtEnd = settings.autoPause && !session.stopsHeld.value)
            } else {
                session.pause()
                // just into the line, so the frame shown isn't the one before it starts
                session.seekTo(cue.start + session.offset.value + LAND_MARGIN_S)
            }
            withTimeoutOrNull(JUMP_WAIT_MS) {
                session.position.first { position ->
                    val offset = session.offset.value
                    track.indexAt(position - offset) == target && (!forward || position > cue.start + offset)
                }
                session.lineIndex.first { it == target }
            }
            jumpingTo = -1
        }
    }
    fun stepWord(forward: Boolean) {
        // still on the way to a line: the next press waits until it's there
        if (jumpingTo >= 0) return
        val line = lookedUpLine
        val playing = lineIndex
        val text = primary?.cues?.getOrNull(line)?.text?.takeIf { it.isNotEmpty() } ?: return
        val asked = generation
        scope.launch {
            val words = splitLines[text] ?: withContext(Dispatchers.IO) {
                runCatching { lineWords(app, text) }.onFailure { app.logError("split '$text'", it) }.getOrNull()
            } ?: return@launch
            keep(words)
            // overtaken while the line was split: by a click, or the next line
            if (generation != asked || session.lineIndex.value != playing) return@launch
            // with the panel put away and nothing open, no word is showing to step from
            val showing = !settings.panelHidden || popupOpen
            val current = lookup?.takeIf { showing && it.lineIndex == line && it.text == text }
            val pending = stepped?.takeIf { showing && it.first == generation }?.second
            val start = pending ?: current?.start
            val length = if (pending != null) 1 else current?.result?.matchLength ?: 0
            val next = words.step(start, length, forward)
            if (next == null) {
                // on from the last word: the next line's first; back from the first, the last line's last
                if (line == playing) stepIntoLine(if (forward) line + 1 else line - 1, forward)
                return@launch
            }
            if (settings.panelHidden || settings.simpleLookup) {
                if (!popupOpen) openedByKey = true
                openPopup()
            }
            startLookup(line, text, next)
            stepped = generation to next
        }
    }
    DisposableEffect(keys, session, styles) {
        keys.onStepWord = ::stepWord
        onDispose { keys.onStepWord = {} }
    }
    val closePopup = {
        popupOpen = false
        openedByKey = false
        // a word in another line, or nothing (a pointer on punctuation): the line playing looked up again
        if (lookup?.lineIndex != lookedUpLine || lookup?.result?.entries?.isEmpty() == true) {
            selection = null
            relook++
        }
        if (resumeAfterPopup) session.play()
        resumeAfterPopup = false
    }.takeIf { popupOpen }
    DisposableEffect(keys, closePopup != null, dictionaryChanges) {
        keys.onDismiss = closePopup
        onDispose { keys.onDismiss = null }
    }
    // the line may not change at once (↓ while paused carries on first), so it closes here
    DisposableEffect(keys) {
        keys.onLineKey = {
            popupOpen = false
            openedByKey = false
            resumeAfterPopup = false
        }
        onDispose { keys.onLineKey = {} }
    }

    val rounded = settings.roundedCorners
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gutter = when {
        !rounded -> MaterialTheme.colorScheme.background
        dark -> Color.Black
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val corners = LocalCorners.current
    val shape = if (rounded) RoundedCornerShape(corners.cardRadius) else RectangleShape
    val gap = if (rounded) corners.cardGap else 0.dp

    CompositionLocalProvider(LocalSubtitleWords provides styles) {
    Box(Modifier.fillMaxSize()) {
    BoxWithConstraints(Modifier.fillMaxSize().background(gutter).padding(gap)) {
        val totalWidth = maxWidth
        var panelFraction by remember { mutableFloatStateOf(settings.panelFraction.coerceIn(0.2f, 0.6f)) }
        Row(Modifier.fillMaxSize()) {
            VideoArea(
                app,
                session,
                keys,
                loading = loading,
                next = next,
                refusal = refusal,
                onPlayNext = { next?.let(onOpenVideo) },
                onBack = onBack,
                dismiss = closePopup,
                overlay = if (panelHidden) {
                    { controlsUp ->
                        LineOverVideo(
                            app = app,
                            session = session,
                            keys = keys,
                            lookup = lookup.takeIf { popupOpen },
                            hasDictionaries = hasDictionaries,
                            setupStatus = setupStatus,
                            controlsUp = controlsUp,
                            onClose = { closePopup?.invoke() },
                            keptOpen = openedByKey,
                            onPointed = { openedByKey = false },
                            onLookup = { line, text, start -> openPopup(); startLookup(line, text, start) },
                            onSelect = { line, text, start, end -> openPopup(); startLookup(line, text, start, end - start) },
                            cardButton = cardButton,
                            simpleEntry = simpleEntry.takeIf { simple },
                            wordAt = { text, index -> splitLines[text]?.wordAt(index) },
                        )
                    }
                } else null,
                modifier = Modifier.weight(1f).fillMaxHeight().clip(shape)
                    // ⌘/Ctrl + scroll: up fills the area, down fits the whole picture
                    .onPointerEvent(PointerEventType.Scroll) { event ->
                        val modifier = event.keyboardModifiers
                        if (!modifier.isMetaPressed && !modifier.isCtrlPressed) return@onPointerEvent
                        val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: return@onPointerEvent
                        if (dy < 0 && !settings.videoFill) settings.updateVideoFill(true)
                        if (dy > 0 && settings.videoFill) settings.updateVideoFill(false)
                        event.changes.forEach { it.consume() }
                    },
            )
            val density = LocalDensity.current
            // put away, the panel slides out to the right and the video takes its place
            AnimatedVisibility(
                !panelHidden,
                enter = expandHorizontally(tween(220), expandFrom = Alignment.Start, clip = false),
                exit = shrinkHorizontally(tween(220), shrinkTowards = Alignment.Start, clip = false),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    // the divider: a hairline, or the gap between cards. The grab area is wider than
                    // what's drawn and sits above both sides, so a thin gap is still easy to catch.
                    Box(
                        Modifier.width(if (rounded) gap else 1.dp).fillMaxHeight().zIndex(1f)
                            .wrapContentWidth(unbounded = true),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!rounded) Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                        Box(
                            Modifier.requiredWidth(11.dp).fillMaxHeight()
                                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures(
                                        onDragEnd = { settings.updatePanelFraction(panelFraction) },
                                    ) { change, amount ->
                                        change.consume()
                                        val widthPx = with(density) { totalWidth.toPx() }
                                        panelFraction = (panelFraction - amount / widthPx).coerceIn(0.2f, 0.6f)
                                    }
                                },
                        )
                    }
                    StudyPanel(
                        app = app,
                        session = session,
                        keys = keys,
                        status = panelStatus,
                        note = readingNote,
                        lookup = lookup,
                        hasDictionaries = hasDictionaries,
                        setupStatus = setupStatus,
                        onBack = onBack,
                        onLookup = { line, text, start -> if (simple) openPopup(); startLookup(line, text, start) },
                        onSelect = { line, text, start, end -> if (simple) openPopup(); startLookup(line, text, start, end - start) },
                        cardButton = cardButton,
                        // simple lookup: the lines around the one playing, entries opening under theirs
                        transcript = if (simple) {
                            { modifier, parting, spot ->
                                Transcript(
                                    app, session, keys, panelStatus, lookup, ahead, open = popupOpen,
                                    onLookup = { line, text, start -> openPopup(); startLookup(line, text, start) },
                                    onSelect = { line, text, start, end -> openPopup(); startLookup(line, text, start, end - start) },
                                    // as the line buttons do, it stops at the line's end if every line stops
                                    onPlay = { line, text, start -> playFrom(line, text, start) },
                                    entry = { at, modifier -> simpleEntry(at, modifier.fillMaxWidth()) },
                                    modifier = modifier,
                                    parting = parting,
                                    spot = spot,
                                )
                            }
                        } else null,
                        modifier = Modifier.width(totalWidth * panelFraction).fillMaxHeight().clip(shape),
                    )
                }
            }
        }
    }
    // the first video: how to work the player, over it, paused until it's done
    if (!settings.playerTutorialSeen) {
        PlayerTutorial(
            keys,
            ankiEnabled = settings.ankiEnabled,
            onFinish = {
                settings.updatePlayerTutorialSeen(true)
                session.play()
            },
            keyMap = settings.keyMap,
        )
    }
    LoadingCover(loading)
    }
    }
}

/** The longest a video stays covered: past this, whatever hasn't come in comes in on view. */
private const val LOADING_LIMIT_MS = 4000L

/** How long the controls stay after the mouse stops moving over the video. */
private const val CONTROLS_TIMEOUT_MS = 2000L
private const val NOTICE_MS = 1500L
/** The bar's height: one row. */
private val BAR_HEIGHT = 40.dp
/**
 * The video, with controls that show on mouse movement or while paused and otherwise get out of
 * the way. A stop at the end of a line isn't a pause the user asked for, so it leaves them hidden.
 *
 * With the panel put away (Full) the line sits where the controls were, and they keep out of the
 * way of it: the mouse moving shows only the pointer. All of them (the bar, the way back to the
 * library top right, and the traffic lights) come for the pointer anywhere outside [QuietArea]:
 * a band along the top, down the sides, and under the line, widening into the bottom corners.
 * They stay while it's on them, and otherwise until it's been still out there, or back in the
 * quiet area, for as long as the controls take to go anywhere else.
 *
 * While [loading] (covered) the controls stay down, though the video waits paused.
 *
 * [overlay] is drawn over it all, told whether the controls are up; while [dismiss] is set, a
 * click on the video calls it instead of playing or pausing. A drag on the video moves the window,
 * except where the line, a lookup or the controls take it.
 */
@Composable
private fun VideoArea(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    loading: Boolean,
    next: Video?,
    refusal: String?,
    onPlayNext: () -> Unit,
    onBack: () -> Unit,
    dismiss: (() -> Unit)?,
    overlay: (@Composable BoxScope.(controlsUp: Boolean) -> Unit)?,
    modifier: Modifier,
) {
    val paused by session.paused.collectAsState()
    val stoppedAtLine by session.stoppedAtLine.collectAsState()
    val ended by session.ended.collectAsState()
    val currentDismiss by rememberUpdatedState(dismiss)
    val offerNext = ended && next != null
    DisposableEffect(offerNext) {
        keys.onPlayNext = onPlayNext.takeIf { offerNext }
        onDispose { keys.onPlayNext = null }
    }
    var lastMove by remember { mutableLongStateOf(0L) }
    var overControls by remember { mutableStateOf(false) }
    // a menu opened from the controls keeps them up: the pointer is over the menu, not them
    var menuOpen by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(lastMove) {
        moving = lastMove > 0
        delay(CONTROLS_TIMEOUT_MS)
        moving = false
    }
    // Full: when the pointer last moved outside the quiet area, and whether that was lately; moving
    // back in leaves the controls to time out rather than taking them away
    var lastAtEdge by remember { mutableLongStateOf(0L) }
    var edgeLately by remember { mutableStateOf(false) }
    LaunchedEffect(lastAtEdge) {
        edgeLately = lastAtEdge > 0
        delay(CONTROLS_TIMEOUT_MS)
        edgeLately = false
    }
    val full = app.settings.panelHidden
    // Full: whether the pointer is outside the quiet area, which brings the controls up
    var atEdge by remember { mutableStateOf(false) }
    // whether the pointer has left the video, where it can't be seen to stop: no timer runs then
    var gone by remember { mutableStateOf(false) }
    // a scrub keeps them up, wherever the drag goes
    var scrubbing by remember { mutableStateOf(false) }
    // a layout change takes the controls away under the pointer, so no Exit comes to say it's gone
    LaunchedEffect(full) {
        overControls = false
        menuOpen = false
        atEdge = false
        lastAtEdge = 0L
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val visible = if (loading) {
        false
    } else if (full) {
        edgeLately || (atEdge && gone) || overControls || menuOpen || scrubbing
    } else {
        (paused && !stoppedAtLine) || moving || overControls || menuOpen || scrubbing
    }
    // the traffic lights are controls too
    LaunchedEffect(visible) { keys.chromeVisible = visible }
    DisposableEffect(Unit) { onDispose { keys.chromeVisible = true } }
    Box(
        modifier.background(Color.Black)
            .onSizeChanged { size = it }
            .onPointerEvent(PointerEventType.Move) { event ->
                lastMove = System.nanoTime()
                gone = false
                if (!app.settings.panelHidden) return@onPointerEvent
                val at = event.changes.firstOrNull()?.position ?: return@onPointerEvent
                if (size.width == 0 || size.height == 0) return@onPointerEvent
                atEdge = !QuietArea.contains(at.x / size.width, at.y / size.height)
                if (atEdge) lastAtEdge = System.nanoTime()
            }
            // left as it is when the pointer leaves: over the traffic lights it has left the content
            // too, and past the window's edge it's still on its way to the controls
            .onPointerEvent(PointerEventType.Exit) {
                moving = false
                gone = true
            }
            .pointerHoverIcon(if (visible || moving) PointerIcon.Default else HiddenCursor)
            .pointerInput(session) {
                detectTapGestures(
                    onTap = { currentDismiss?.invoke() ?: session.togglePause() },
                    onDoubleTap = { keys.onToggleFullscreen() },
                )
            }
            // after the taps, so it sees a drag first and the tap gives way to it
            .dragMovesWindow(),
    ) {
        VideoSurface(session.player, Modifier.fillMaxSize())
        if (refusal != null) {
            Text(
                refusal,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )
        }
        val notice = keys.notice
        var showNotice by remember { mutableStateOf(false) }
        LaunchedEffect(notice) {
            if (notice == null) return@LaunchedEffect
            showNotice = true
            delay(NOTICE_MS)
            showNotice = false
        }
        AnimatedVisibility(
            showNotice,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(400)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp),
        ) {
            Text(
                notice?.text.orEmpty(),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        AnimatedVisibility(
            offerNext,
            enter = fadeIn(tween(300)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            next?.let { NextEpisode(app.settings.title(it), accentOnVideo(), onPlayNext) }
        }
        AnimatedVisibility(
            visible,
            enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 3 },
            exit = fadeOut(tween(400)) + slideOutVertically(tween(400)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onPointerEvent(PointerEventType.Enter) { overControls = true }
                .onPointerEvent(PointerEventType.Exit) { overControls = false },
        ) {
            Controls(app, session, keys, onMenu = { menuOpen = it }, onScrubbing = { scrubbing = it })
        }
        if (app.settings.panelHidden) {
            LinedUpNote(app, session, Modifier.align(Alignment.TopCenter).padding(top = 58.dp), overlay = true)
        }
        // over the bar, so the line stays hoverable where the bar's shading reaches up behind it
        overlay?.invoke(this, visible)
        // nothing marks it, but where the app draws the window's frame the video's top moves the
        // window, as a title bar would; under the Library button, so that still takes its clicks
        if (ownsFrame) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(HeaderHeight).movesWindow())
        // with the panel put away, so is its header: the way back to the library comes top right,
        // clear of the traffic lights, or top left where the window's own buttons hold the right
        AnimatedVisibility(
            visible && full,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(400)),
            modifier = Modifier.align(if (ownsFrame) Alignment.TopStart else Alignment.TopEnd)
                .padding(top = 8.dp, start = 12.dp, end = 8.dp)
                .onPointerEvent(PointerEventType.Enter) { overControls = true }
                .onPointerEvent(PointerEventType.Exit) { overControls = false },
        ) {
            TextAction(
                tr("‹ Library"),
                onClick = onBack,
                color = Color.White,
                hoverColor = Color.White,
                style = MaterialTheme.typography.labelLarge.copy(shadow = Shadow(Color.Black, Offset(0f, 1f), blurRadius = 4f)),
            )
        }
    }
}

/** The theme's own accent for things over the video, lifted a little towards white so it shows on the dark of a video. */
@Composable
private fun accentOnVideo(): Color = lerp(MaterialTheme.colorScheme.primary, Color.White, 0.15f)

/** Offered over the last frame: the next video in the folder, a click (or Return) away. */
@Composable
private fun NextEpisode(title: String, accent: Color, onPlay: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Column(
        Modifier.padding(24.dp).widthIn(max = 420.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(if (hovered) 0xE6000000 else 0xCC000000))
            .hoverable(interaction)
            // consumes the click, so it doesn't reach the video and toggle pause
            .clickable(interaction, indication = null, onClick = onPlay)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(tr("Next episode"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                "▶",
                style = MaterialTheme.typography.titleMedium,
                color = if (hovered) accent else Color.White,
            )
        }
    }
}

private val HiddenCursor = PointerIcon(
    java.awt.Toolkit.getDefaultToolkit().createCustomCursor(
        java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB),
        java.awt.Point(0, 0),
        "hidden",
    )
)

/**
 * The bar along the bottom of the video, one compact row and the same in both layouts: play,
 * the time, the seek bar across the middle, then the line buttons and the stop at the line's end,
 * the volume, the menus and the panel, and off macOS (where the green traffic light does it) full
 * screen. While the seek bar is pointed at or dragged, the picture from that point and its time
 * show over it ([SeekBarPreview]). [onScrubbing] tells while a scrub is under way.
 */
@Composable
private fun Controls(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    onMenu: (Boolean) -> Unit,
    onScrubbing: (Boolean) -> Unit,
) {
    val position by session.position.collectAsState()
    val duration by session.duration.collectAsState()
    val paused by session.paused.collectAsState()
    var scrubbing by remember { mutableStateOf<Double?>(null) }
    // the point under the pointer on the seek bar, and where the seek bar is along the bar
    var pointedAt by remember { mutableStateOf<Double?>(null) }
    var barX by remember { mutableFloatStateOf(0f) }
    var trackX by remember { mutableFloatStateOf(0f) }
    var trackWidth by remember { mutableIntStateOf(0) }
    val white = Color.White
    val muted = white.copy(alpha = 0.85f)
    val accent = accentOnVideo()
    val previewAt = scrubbing ?: pointedAt
    Box {
        SeekBarPreview(
            session.previews,
            at = previewAt,
            duration = duration,
            x = trackX - barX + if (duration > 0) ((previewAt ?: 0.0) / duration).toFloat().coerceIn(0f, 1f) * trackWidth else 0f,
        )
        Row(
            Modifier.fillMaxWidth().height(BAR_HEIGHT)
                .onGloballyPositioned { barX = it.positionInWindow().x }
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction(
                if (paused) "▶" else "❚❚",
                onClick = session::togglePause,
                color = white,
                style = MaterialTheme.typography.titleMedium,
                hoverColor = white,
            )
            // digits of one width, and room for the longest the time gets, so the bar beside it never moves
            val timeStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
            Box {
                Text("${formatTime(duration).replace(Regex("\\d"), "0")} / ${formatTime(duration)}", style = timeStyle, color = Color.Transparent)
                Text("${formatTime(scrubbing ?: position)} / ${formatTime(duration)}", style = timeStyle, color = muted)
            }
            Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Scrubber(
                    position = scrubbing ?: position,
                    duration = duration,
                    onScrub = {
                        scrubbing = it
                        onScrubbing(true)
                    },
                    onScrubEnd = {
                        scrubbing?.let(session::seekTo)
                        scrubbing = null
                        onScrubbing(false)
                    },
                    modifier = Modifier.semantics { contentDescription = tr("Seek") }
                        .onGloballyPositioned {
                            trackX = it.positionInWindow().x
                            trackWidth = it.size.width
                        },
                    color = accent,
                    onPoint = { pointedAt = it },
                    pointedAt = previewAt,
                )
            }
            LineButtons(app, session, color = muted, hoverColor = white)
            // the panel's footer has the same one, so it's only here while the panel is away
            if (app.settings.panelHidden) LineStopButton(app, session, color = muted, hoverColor = white, accent = accent)
            VolumeControl(app.settings, session, color = muted, hoverColor = white, accent = accent)
            // on macOS the panel's header has the same cog, so it's only here while the panel is away
            if (ownsFrame || app.settings.panelHidden) TrackMenu(app, session, keys, onMenu, color = muted, hoverColor = white)
            ShaderMenu(app, session, onMenu, accent)
            PanelButton(app, color = muted, hoverColor = white)
            if (!isMac) FullscreenButton(keys, app.settings.keyMap.label(PlayerAction.FullScreen), color = muted, hoverColor = white)
        }
    }
}

/**
 * The speaker mutes and unmutes. Hovering it slides out the slider to its left, which sets the
 * volume by a click or a drag; the scroll wheel works over either. Moving the slider unmutes.
 * It follows the pointer from the press, and each change goes straight to the player rather than
 * waiting for the next frame.
 */
@Composable
private fun VolumeControl(settings: Settings, session: PlayerSession, color: Color, hoverColor: Color, accent: Color) {
    val volume = settings.volume
    val muted = settings.muted
    fun set(value: Int) {
        val before = settings.volume
        settings.updateVolume(value)
        if (settings.volume != before) session.player.property("volume", settings.volume.toString())
        if (settings.muted) {
            settings.updateMuted(false)
            session.player.property("mute", "no")
        }
    }
    val area = remember { MutableInteractionSource() }
    val areaHovered by area.collectIsHoveredAsState()
    var held by remember { mutableStateOf(false) }
    Row(
        Modifier.hoverable(area)
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: return@onPointerEvent
                if (dy != 0f) set(settings.volume + if (dy < 0) 5 else -5)
                event.changes.forEach { it.consume() }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // it grows leftwards, so the speaker stays under the pointer
        AnimatedVisibility(
            areaHovered || held,
            enter = expandHorizontally(expandFrom = Alignment.End) + fadeIn(),
            exit = shrinkHorizontally(shrinkTowards = Alignment.End) + fadeOut(),
        ) {
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val thickness by animateDpAsState(if (hovered || held) 5.dp else 3.dp, label = "volume")
            fun at(x: Float, width: Int) = ((x / width).coerceIn(0f, 1f) * 100).roundToInt()
            Canvas(
                Modifier.padding(start = 2.dp, end = 4.dp).width(VOLUME_WIDTH).height(14.dp)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics { contentDescription = tr("Volume") }
                    // no waiting for the release, or for the pointer to travel before a drag counts
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            held = true
                            try {
                                set(at(down.position.x, size.width))
                                drag(down.id) { change ->
                                    change.consume()
                                    set(at(change.position.x, size.width))
                                }
                            } finally {
                                held = false
                            }
                        }
                    },
            ) {
                val h = thickness.toPx()
                val y = (size.height - h) / 2
                val radius = CornerRadius(h / 2)
                val fraction = if (muted) 0f else volume / 100f
                drawRoundRect(Color.White.copy(alpha = 0.28f), Offset(0f, y), Size(size.width, h), radius)
                drawRoundRect(if (hovered || held) accent else Color.White, Offset(0f, y), Size(size.width * fraction, h), radius)
            }
        }
        val hint = if (muted) tr("Unmute") else tr("Mute")
        Hint(hint, null) {
            IconAction(
                {
                    settings.updateMuted(!muted)
                    session.player.property("mute", if (settings.muted) "yes" else "no")
                },
                modifier = Modifier.semantics { contentDescription = hint },
                color = color,
                hoverColor = hoverColor,
            ) { VolumeIcon(it, volume / 100f, muted) }
        }
    }
}

private val VOLUME_WIDTH = 56.dp

/** Anime4K's preset, and its mode under Advanced: the same settings as Settings › Appearance › Shaders. */
@Composable
private fun ShaderMenu(app: DesktopApp, session: PlayerSession, onMenu: (Boolean) -> Unit, accent: Color) {
    val settings = app.settings
    val videoHeight by session.player.videoHeight.collectAsState()
    var open by remember { mutableStateOf(false) }
    // the modes are folded away each time the menu opens
    var advanced by remember { mutableStateOf(false) }
    fun show(value: Boolean) {
        open = value
        if (value) advanced = false
        onMenu(value)
    }
    Box {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        Box(
            Modifier.clip(RoundedCornerShape(6.dp))
                .background(if (hovered || open) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                .hoverable(interaction)
                .clickable(interaction, indication = null) { show(true) }
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = tr("Shaders") }
                .padding(5.dp),
        ) {
            ShaderIcon(if (settings.anime4kPreset != Anime4K.Preset.OFF) accent else Color.White)
        }
        PlayerMenu(expanded = open, onDismiss = { show(false) }, width = 260.dp) {
            @Composable
            fun item(title: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) =
                MenuChoice(title, selected, detail, onClick = onClick)
            MenuGroup("Anime4K", first = true)
            if (!session.player.runsShaders) MenuNote(tr("Needs OpenGL, which isn't available here"))
            Anime4K.Preset.entries.forEach { preset ->
                // Auto says which of Fast and Best it went with
                val note = if (preset == Anime4K.Preset.AUTO) {
                    if (Anime4K.fast(preset, Anime4K.hardware)) Anime4K.Preset.FAST.label else Anime4K.Preset.BEST.label
                } else null
                item(preset.label, settings.anime4kPreset == preset, note) { settings.updateAnime4kPreset(preset) }
            }
            MenuDisclosure(tr("Advanced"), open = advanced) { advanced = !advanced }
            if (advanced) {
                MenuGroup(tr("Mode"))
                item(tr("By video"), settings.anime4kMode == null, Anime4K.modeFor(videoHeight).label) { settings.updateAnime4kMode(null) }
                Anime4K.Mode.entries.forEach { mode ->
                    item(mode.label, settings.anime4kMode == mode) { settings.updateAnime4kMode(mode) }
                }
            }
        }
    }
}

@Composable
fun VideoSurface(player: MpvPlayer, modifier: Modifier = Modifier) {
    val frame by player.frame.collectAsState()
    val stats = remember { FrameStats.takeIf { System.getProperty("mizune.stats") != null } }
    Box(modifier.onSizeChanged { player.setTargetSize(it.width, it.height) }) {
        Canvas(Modifier.fillMaxSize()) {
            val current = frame ?: return@Canvas
            stats?.drawn(current.serial)
            // mpv letterboxes into the target size itself, so the bitmap fills the box
            drawImage(
                current.bitmap.asComposeImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(current.bitmap.width, current.bitmap.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            )
        }
    }
}

@Composable
private fun StudyPanel(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    status: String?,
    note: String?,
    lookup: ActiveLookup?,
    hasDictionaries: Boolean,
    setupStatus: String?,
    onBack: () -> Unit,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    cardButton: (@Composable (TermEntry) -> Unit)?,
    /**
     * In place of the line and its lookup, for simple lookup: told how far it's given way to them (see
     * Transcript's parting), and where to say its card is.
     */
    transcript: (@Composable (Modifier, () -> Float, CardSpot) -> Unit)?,
    modifier: Modifier,
) {
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val lineActive by session.lineActive.collectAsState()
    val linesRead by session.linesRead.collectAsState()
    var mouseHold by remember { mutableStateOf(false) }

    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxLineHeight = maxHeight * 0.4f
            // the simple lookup's transcript, or the traditional lookup: the line, and every entry under it.
            // Switching (Full lookup, and Simple lookup back) grows the lookup out of the card, the
            // transcript's lines parting for it, and shrinks it back in; the last transcript is kept for that
            var lastTranscript by remember { mutableStateOf(transcript) }
            if (transcript != null) lastTranscript = transcript
            val grown = remember { Animatable(if (transcript != null) 0f else 1f) }
            LaunchedEffect(transcript != null) {
                grown.animateTo(if (transcript != null) 0f else 1f, tween(GROW_MS, easing = FastOutSlowInEasing))
            }
            val spot = remember { CardSpot() }
            // each while it shows at all, from the moment the switch is made
            val transcriptShows by remember { derivedStateOf { grown.value < 1f } }
            val lookupShows by remember { derivedStateOf { grown.value > 0f } }
            Column(Modifier.fillMaxSize()) {
                PanelHeader(app, session, keys, note, onBack)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (transcript != null || transcriptShows) lastTranscript?.invoke(Modifier.fillMaxSize(), { grown.value }, spot)
                    if (transcript == null || lookupShows) GrownFromCard({ grown.value }, spot) {
                        Column(Modifier.fillMaxSize()) {
                            CurrentLine(
                                track = primary,
                                secondary = secondary,
                                lineIndex = lineIndex,
                                lineActive = lineActive,
                                linesRead = linesRead,
                                status = status,
                                lookup = lookup,
                                textSize = app.settings.subtitleSize,
                                peeking = keys.peeking || mouseHold,
                                peekOff = app.settings.peekLanguage == null,
                                onHold = { mouseHold = it },
                                onCharTap = onLookup,
                                onSelect = onSelect,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = maxLineHeight),
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (lookup != null) {
                                    DictionaryPanel(
                                        lookup = lookup,
                                        hasDictionaries = hasDictionaries,
                                        setupStatus = setupStatus,
                                        noDictionariesMessage = noDictionariesMessage,
                                        nothingFoundMessage = tr("Nothing to look up here. Click or drag across a word to try another spot."),
                                        entryAction = cardButton,
                                    )
                                } else if (setupStatus != null) {
                                    Text(
                                        setupStatus,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PanelFooter(app, session)
            }
        }
    }
}

/**
 * Back to the library, what Anki is doing (or [note], while picture subtitles are being read),
 * the subtitle offset when it isn't zero, and the track menu.
 */
@Composable
private fun PanelHeader(app: DesktopApp, session: PlayerSession, keys: PlayerKeys, note: String?, onBack: () -> Unit) {
    val offset by session.offset.collectAsState()
    val ankiStatus by app.anki.status.collectAsState()
    // same height as the other headers, so it lines up with the traffic lights across the window
    Row(
        // the panel runs to the window's right edge, under the window's buttons where the app draws them
        Modifier.fillMaxWidth().height(HeaderHeight).movesWindow().padding(start = 8.dp, end = 8.dp + HeaderEnd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextAction(tr("‹ Library"), onClick = onBack)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            LinedUpNote(app, session) {
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                } else {
                    AnkiStatusText(ankiStatus)
                }
            }
        }
        if (offset != 0.0) {
            Text(
                "%+.1f s".format(offset),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        // the play bar has the same menu, and leaves it to this one while the panel is open; where
        // the window's buttons end the header, it'd sit oddly beside them, so only macOS has it here
        if (!ownsFrame) TrackMenu(app, session, keys)
    }
}

/** The player's audio, picture and subtitle controls. */
@Composable
private fun TrackMenu(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    onMenu: (Boolean) -> Unit = {},
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val settings = app.settings
    val audioTracks by session.audioTracks.collectAsState()
    val audioTrack by session.audioTrack.collectAsState()
    val tracks by session.tracks.collectAsState()
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    var open by remember { mutableStateOf(false) }
    // which groups' other languages have been unfolded, kept while the player's up
    var section by remember { mutableStateOf<String?>(null) }
    val unfolded = remember { mutableStateMapOf<String, Boolean>() }
    val timingScope = rememberCoroutineScope()
    fun show(value: Boolean) {
        open = value
        onMenu(value)
    }
    Box {
        IconAction(
            onClick = { show(true) },
            modifier = Modifier.padding(start = 4.dp).semantics { contentDescription = tr("Tracks") },
            color = color,
            hoverColor = hoverColor,
        ) { TimingCog(app, session, it) }
        PlayerMenu(expanded = open, onDismiss = { show(false) }) {
            @Composable
            fun item(title: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) =
                MenuChoice(title, selected, detail, onClick = onClick)
            @Composable
            fun <T> folded(group: String, list: List<T>, shown: (T) -> Boolean, selected: (T) -> Boolean, row: @Composable (T) -> Unit) =
                FoldedChoices(list, shown, selected, unfolded[group] == true, { unfolded[group] = unfolded[group] != true }, row)
            @Composable
            fun section(id: String, title: String, value: String? = null, body: @Composable ColumnScope.() -> Unit) {
                MenuSection(title, value, section == id, { section = if (section == id) null else id }, body)
            }
            val warning = LocalAnkiWarning.current
            if (warning != null) AnkiBanner(warning)
            MenuGroup(tr("Picture"), first = warning == null)
            MenuToggles(
                listOf(
                    MenuToggle(tr("Fill"), settings.videoFill, { FillIcon(it) }, settings::updateVideoFill),
                    MenuToggle(tr("Frame"), settings.roundedCorners, { FrameIcon(it) }, settings::updateRoundedCorners),
                ),
            )
            if (audioTracks.isNotEmpty()) {
                section("audio", tr("Audio"), audioTracks.firstOrNull { it.id == audioTrack }?.audioTitle()) {
                    folded("audio", audioTracks, { SubtitleFiles.codeForTag(it.language) == "ja" }, { it.id == audioTrack }) { track ->
                        item(track.audioTitle(), track.id == audioTrack, track.detail) { session.selectAudio(track) }
                    }
                }
            }
            MenuGroup(tr("Subtitles"))
            if (tracks.isNotEmpty()) {
                section("study", tr("Study"), primary?.let(::timingTitle) ?: tr("None")) {
                    folded("study", tracks, { SubtitleFiles.isJapanese(it) }, { it === primary }) { track ->
                        val known = LocalKnownWords.current
                        val score = if (open && known != null && SubtitleFiles.isJapanese(track)) {
                            rememberComprehension(app, known, session.video, track)
                        } else null
                        val detail = if (score?.percent == null) track.trackDetail() else "${score.label} · ${track.trackDetail()}"
                        item(track.trackTitle(tracks), track === primary, detail) { session.selectPrimary(track) }
                    }
                }
                section("translation", tr("Translation"), secondary?.let(::timingTitle) ?: tr("None")) {
                    item(tr("None"), secondary == null) { session.selectSecondary(null) }
                    val peek = settings.peekLanguage
                    fun rank(track: SubtitleTrack) = when (SubtitleFiles.effectiveLanguage(track)) {
                        peek -> 0
                        "ja" -> 1
                        else -> 2
                    }
                    folded("translation", tracks.filter { it !== primary }.sortedBy(::rank), { rank(it) < 2 }, { it === secondary }) { track ->
                        item(track.trackTitle(tracks), track === secondary, track.trackDetail()) { session.selectSecondary(track) }
                    }
                }
            }
            if (primary != null || secondary != null) {
                section("timing", tr("Timing"), timingStatus(app.subtitleSources, session, primary, secondary)) {
                    TimingItems(app, session, timingScope)
                }
            }
            section("files", tr("Add subtitles…")) {
                SubtitleFileItems(app, session, timingScope) {
                    show(false)
                    keys.sourcePickerOpen = true
                }
            }
        }
    }
}

/**
 * [list]'s choices: those [shown] says, then the rest under Other languages, folded away unless
 * it's been [unfolded] or one of them is [selected]. With only a few others, they're all shown.
 */
@Composable
internal fun <T> ColumnScope.FoldedChoices(
    list: List<T>,
    shown: (T) -> Boolean,
    selected: (T) -> Boolean,
    unfolded: Boolean,
    onFold: () -> Unit,
    row: @Composable (T) -> Unit,
) {
    val main = list.filter(shown)
    val rest = list.filterNot(shown)
    if (rest.size <= 2 || main.isEmpty()) {
        list.forEach { row(it) }
        return
    }
    main.forEach { row(it) }
    val open = unfolded || rest.any(selected)
    MenuFold(tr("Other languages"), rest.size, open, onClick = onFold)
    MenuFoldBody(open) { rest.forEach { row(it) } }
}

/** Blocking. Keep the original lookup as a fallback for names and lines without study words. */
internal fun autoLookup(
    app: DesktopApp,
    lineIndex: Int,
    text: String,
    words: LineWords? = lineWords(app, text),
    deck: Set<String>? = null,
    frequency: Boolean = true,
): ActiveLookup = SubtitleLookup(app.lookup, text).automatic(lineIndex, words, deck, frequency, app::logError)

/** How many split lines are kept before starting again: an episode's worth. */
private const val SPLIT_LINES_KEPT = 1_000

/** The longest the panel waits on a transcript click's jump before looking lines up again. */
private const val JUMP_WAIT_MS = 2_000L
/** How far into a line a paused jump lands, so the frame shown is the line's own. */
private const val LAND_MARGIN_S = 0.05

internal val PEEK_OFF: String get() = tr("Peeking is off. Choose a peek language in Settings, or a translation track under ⚙.")

@Composable
private fun CurrentLine(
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
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (track == null || track.cues.isEmpty()) {
            Text(
                status.orEmpty(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(20.dp),
            )
            return@Box
        }
        val cue = remember(track, lineIndex, linesRead) { track.cues.getOrNull(lineIndex) }
        if (cue == null) {
            Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Box
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            val highlight = lookup?.takeIf { it.lineIndex == lineIndex && it.result != null && it.result.matchLength > 0 }
                ?.let { it.start until it.start + it.result!!.matchLength }
            // the Japanese and its English are both laid out all the time, one over the other, so the
            // line gets room for whichever is bigger and holding to peek only fades between them
            val japaneseAlpha by animateFloatAsState(if (peeking) 0f else 1f, label = "japaneseAlpha")
            TappableText(
                text = cue.text,
                wordStyles = subtitleStyles(cue.text, alpha = if (lineActive) 1f else 0.75f),
                highlight = highlight,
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
                onTap = { onCharTap(lineIndex, cue.text, it) },
                onHold = onHold,
                onSelect = { start, end -> onSelect(lineIndex, cue.text, start, end) },
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = japaneseAlpha },
            )
            val translation = secondary?.translationFor(cue.start, cue.end)
            // with no translation to show, saying so only while peeking
            val english = translation ?: (if (secondary == null) {
                if (peekOff) PEEK_OFF else tr("No subtitles in your peek language. Pick a translation track under ⚙.")
            } else {
                tr("Nothing here in your peek language.")
            }).takeIf { peeking }
            if (english != null) {
                val englishAlpha by animateFloatAsState(if (peeking) 1f else 0f, label = "englishAlpha")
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
                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 22.sp, stepSize = 1.sp),
                    modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = englishAlpha },
                )
            }
        }
    }
}

/**
 * What happens when the line playing ends, from the stop-at-end setting and the keys pressed
 * since, as the stop button's hint says it.
 */
private enum class LineStop {
    EVERY_LINE, HELD, THIS_LINE, NONE;

    val hint: String get() = when (this) {
        EVERY_LINE -> tr("Stopping at the end of each line")
        HELD -> tr("Stops held off by H or L: click to stop again")
        THIS_LINE -> tr("Stopping at the end of this line")
        NONE -> tr("Stop at the end of each line")
    }
}

@Composable
private fun lineStop(app: DesktopApp, session: PlayerSession): LineStop {
    val held by session.stopsHeld.collectAsState()
    val once by session.stopsOnce.collectAsState()
    return when {
        app.settings.autoPause && !held -> LineStop.EVERY_LINE
        app.settings.autoPause -> LineStop.HELD
        once -> LineStop.THIS_LINE
        else -> LineStop.NONE
    }
}

/** Line controls on the left, the lookup switch on the right. */
@Composable
private fun PanelFooter(app: DesktopApp, session: PlayerSession) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        LineButtons(app, session)
        LineStopButton(app, session)
        Spacer(Modifier.weight(1f))
        FullLookupButton(app)
    }
}

/**
 * The switch between simple lookup and the traditional one, the full lookup. Its picture is the
 * layout in view, a card between lines or the full entry, and grows from one to the other as the
 * switch is made; on, in the theme's colour, while the full lookup is up. It sticks, as Settings'
 * Simple lookup does.
 */
@Composable
internal fun FullLookupButton(
    app: DesktopApp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val full = !app.settings.simpleLookup
    val hint = if (full) tr("Back to simple lookup") else tr("Full lookup")
    val layout by animateFloatAsState(if (full) 1f else 0f, tween(GROW_MS, easing = FastOutSlowInEasing), label = "lookupLayout")
    Hint(hint, null) {
        IconAction(
            { app.settings.updateSimpleLookup(full) },
            modifier = Modifier
                .background(accent.copy(alpha = 0.16f * layout), RoundedCornerShape(6.dp))
                .semantics { contentDescription = hint },
            color = lerp(color, accent, layout),
            hoverColor = lerp(hoverColor, accent, layout),
        ) { LookupLayoutIcon(it, layout) }
    }
}

/** Over the video, between simple lookup's entry and the traditional lookup's: the box's change of size. */
private const val POPUP_SWITCH_MS = 300

/** Between simple lookup and the traditional one: how long the lookup takes to grow out of the card, or back in. */
private const val GROW_MS = 420

/**
 * Back a line, replay it, on a line. Back and on keep to what the stop button says, as ↑ and ↓ do,
 * so they never change whether playback stops; replay stops at the line's end, as ; does.
 */
@Composable
private fun LineButtons(
    app: DesktopApp,
    session: PlayerSession,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val stopping = lineStop(app, session) == LineStop.EVERY_LINE
    val keyMap = app.settings.keyMap
    /** "↑, or J to stop at its end", with whichever of the two actions have keys. */
    fun lineKeys(move: PlayerAction, stop: PlayerAction): String? {
        val keys = keyMap.label(move)
        val stopKeys = keyMap.label(stop)?.let { tr("{0} to stop at its end", it) }
        return if (keys != null && stopKeys != null) tr("{0}, or {1}", keys, stopKeys) else keys ?: stopKeys
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Hint(tr("Previous line"), lineKeys(PlayerAction.PreviousLineAsSet, PlayerAction.PreviousLineStop)) {
            IconAction({ session.previousLine(stopAtEnd = stopping) }, color = color, hoverColor = hoverColor) {
                LineSkipIcon(it, forward = false)
            }
        }
        Hint(tr("Replay this line"), keyMap.label(PlayerAction.ReplayLine)) {
            IconAction({ session.replayLine(stopAtEnd = true) }, color = color, hoverColor = hoverColor) { ReplayIcon(it) }
        }
        Hint(tr("Next line"), lineKeys(PlayerAction.NextLineAsSet, PlayerAction.NextLineStop)) {
            IconAction({ session.nextLine(stopAtEnd = stopping) }, color = color, hoverColor = hoverColor) {
                LineSkipIcon(it, forward = true)
            }
        }
    }
}

/**
 * Stop at the end of every line, on or off. Lit while playback will stop at a line's end, faintly
 * while the setting is held off by H or L (a click then stops again); its hint says which.
 */
@Composable
private fun LineStopButton(
    app: DesktopApp,
    session: PlayerSession,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hoverColor: Color = MaterialTheme.colorScheme.onSurface,
    /** The colour while it's on: the theme's own, unless it sits somewhere dark. */
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val stop = lineStop(app, session)
    Hint(stop.hint, app.settings.keyMap.label(PlayerAction.StopEveryLine)) {
        IconAction(
            { session.setAutoPause(stop != LineStop.EVERY_LINE) },
            modifier = Modifier
                .background(if (stop == LineStop.EVERY_LINE) accent.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(6.dp))
                .semantics { contentDescription = stop.hint },
            color = when (stop) {
                LineStop.EVERY_LINE, LineStop.THIS_LINE -> accent
                LineStop.HELD -> accent.copy(alpha = 0.5f)
                LineStop.NONE -> color
            },
            hoverColor = if (stop == LineStop.NONE) hoverColor else accent,
        ) { LineStopIcon(it) }
    }
}

/** Puts the study panel away (Full), or brings it back. */
@Composable
private fun PanelButton(app: DesktopApp, color: Color, hoverColor: Color) {
    val hidden = app.settings.panelHidden
    val hint = if (hidden) tr("Bring the panel back") else tr("Put the panel away")
    Hint(hint, app.settings.keyMap.label(PlayerAction.Panel)) {
        IconAction(
            { app.settings.updatePanelHidden(!hidden) },
            modifier = Modifier.semantics { contentDescription = hint },
            color = color,
            hoverColor = hoverColor,
        ) { PanelIcon(it, shown = !hidden) }
    }
}

@Composable
private fun FullscreenButton(keys: PlayerKeys, key: String?, color: Color, hoverColor: Color) {
    val hint = if (keys.fullscreen) tr("Leave full screen") else tr("Full screen")
    Hint(hint, key) {
        IconAction(
            { keys.onToggleFullscreen() },
            modifier = Modifier.semantics { contentDescription = hint },
            color = color,
            hoverColor = hoverColor,
        ) { FullscreenIcon(it, full = keys.fullscreen) }
    }
}

/** What a control does and its key (if it has one), shown after the pointer rests on it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Hint(text: String, key: String?, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = {
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                Text(
                    buildAnnotatedString {
                        append(text)
                        if (key != null) {
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.65f))) { append("  $key") }
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        },
        delayMillis = 500,
        tooltipPlacement = TooltipPlacement.ComponentRect(
            anchor = Alignment.TopCenter,
            alignment = Alignment.TopCenter,
            offset = DpOffset(0.dp, (-6).dp),
        ),
    ) { content() }
}

/**
 * With the panel put away, the line goes over the video, as subtitles do: the word under the
 * pointer (or clicked, or dragged across) opens its [lookup] above the line, which closes as soon
 * as the pointer leaves both. The line shows while it's spoken, while paused, and while a lookup
 * is open. It sits where the bar would be, and rises above it while that's up.
 */
@Composable
private fun BoxScope.LineOverVideo(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    lookup: ActiveLookup?,
    hasDictionaries: Boolean,
    setupStatus: String?,
    controlsUp: Boolean,
    onClose: () -> Unit,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    cardButton: (@Composable (TermEntry) -> Unit)?,
    /** Opened from the keyboard: it stays without the pointer, until the pointer has been on it. */
    keptOpen: Boolean = false,
    onPointed: () -> Unit = {},
    /** For simple lookup, the short entry in place of the full ones; it's as tall as it needs. */
    simpleEntry: (@Composable (ActiveLookup, Modifier) -> Unit)? = null,
    /** The word holding a line's character, if the line's been split into words. */
    wordAt: (String, Int) -> IntRange? = { _, _ -> null },
) {
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val lineActive by session.lineActive.collectAsState()
    val linesRead by session.linesRead.collectAsState()
    val paused by session.paused.collectAsState()
    var mouseHold by remember { mutableStateOf(false) }
    var overLine by remember { mutableStateOf(false) }
    var overLookup by remember { mutableStateOf(false) }
    val pointedAt = overLine || overLookup
    // a word clicked stays up while the pointer crosses other words, as on its way to a second row,
    // until it leaves the line and the entries
    var pinned by remember(lineIndex) { mutableStateOf(false) }
    // meanwhile, a faint pill behind the word under the pointer, so it's clear what a click would pick
    var underPointer by remember(lineIndex) { mutableStateOf<Int?>(null) }
    // gone as soon as the pointer is: the gap up to the entries counts as theirs, so crossing it
    // never leaves both
    LaunchedEffect(lookup != null, pointedAt) {
        if (!pointedAt) pinned = false
        if (pointedAt) onPointed()
        if (lookup != null && !pointedAt && !keptOpen) onClose()
    }
    // it rises above the bar while that's up, but never moves out from under the pointer or its
    // entries: there it waits for them to be left
    var raised by remember { mutableStateOf(controlsUp) }
    val still = pointedAt || lookup != null
    LaunchedEffect(controlsUp, still) { if (!still) raised = controlsUp }
    val cue = remember(primary, lineIndex, linesRead) { primary?.cues?.getOrNull(lineIndex) }
    val textSize = app.settings.subtitleSize

    BoxWithConstraints(Modifier.matchParentSize()) {
        // at rest, clear of the strip under it that brings the controls up (see QuietArea)
        val rest = maxOf(32.dp, maxHeight * QuietArea.LINE_REST)
        val lift by animateDpAsState(if (raised) maxOf(rest, BAR_HEIGHT + 16.dp) else rest, tween(300), label = "lineLift")
        val lookupHeight = minOf(360.dp, maxHeight * 0.5f)
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 40.dp, end = 40.dp, bottom = lift),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // only once there's something to show: a question mark or a name has no entry, and a box
            // over the video saying so, or an empty one while it looks, is just in the way
            val worth = lookup != null && (!hasDictionaries || lookup.result?.entries?.isNotEmpty() == true)
            // the short entry kept, for fading it out
            var lastSimpleEntry by remember { mutableStateOf(simpleEntry) }
            if (simpleEntry != null) lastSimpleEntry = simpleEntry
            // switching between simple lookup and the full one, the box keeps its width and goes to the
            // other's height, from the bottom, its line, up, as one fades into the other; so the switch,
            // in its corner, stays where it is
            if (worth) {
                Box(
                    Modifier.widthIn(max = 460.dp).fillMaxWidth()
                        .onPointerEvent(PointerEventType.Enter) { overLookup = true }
                        .onPointerEvent(PointerEventType.Exit) { overLookup = false }
                        .padding(bottom = 12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth()
                            // clicks inside stay inside, rather than reaching the video and closing it
                            .pointerInput(Unit) { detectTapGestures {} },
                    ) {
                        Box(Modifier.fillMaxWidth()) {
                            AnimatedContent(
                                simpleEntry != null,
                                transitionSpec = {
                                    (fadeIn(tween(POPUP_SWITCH_MS / 2, delayMillis = POPUP_SWITCH_MS / 2)) togetherWith fadeOut(tween(POPUP_SWITCH_MS / 2)))
                                        .using(SizeTransform(clip = true) { _, _ -> tween(POPUP_SWITCH_MS, easing = FastOutSlowInEasing) })
                                },
                                contentAlignment = Alignment.BottomCenter,
                                label = "popupLookup",
                            ) { simple ->
                                val shown = lastSimpleEntry.takeIf { simple }
                                if (shown != null) {
                                    val scroll = rememberScrollState()
                                    Box(Modifier.fillMaxWidth().heightIn(max = lookupHeight)) {
                                        shown(lookup, Modifier.verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 18.dp))
                                        Scrollbar(scroll)
                                    }
                                } else {
                                    Box(Modifier.fillMaxWidth().height(lookupHeight)) {
                                        DictionaryPanel(
                                            lookup = lookup,
                                            hasDictionaries = hasDictionaries,
                                            setupStatus = setupStatus,
                                            noDictionariesMessage = noDictionariesMessage,
                                            nothingFoundMessage = tr("Nothing to look up here. Point at another word to try another spot."),
                                            entryAction = cardButton,
                                        )
                                    }
                                }
                            }
                            // the switch, one for both, pinned to the corner, so it goes with it as the box
                            // changes size: as far in from the bottom as the end, which puts it level with
                            // Save word; backed with the box's colour, for entries going under it
                            Box(
                                Modifier.align(Alignment.BottomEnd).padding(20.dp)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp)),
                            ) { FullLookupButton(app) }
                        }
                    }
                }
            }
            if (cue != null && cue.text.isNotEmpty() && (lineActive || paused || lookup != null)) {
                val peeking = keys.peeking || mouseHold
                val translation = secondary?.translationFor(cue.start, cue.end)
                val shadow = Shadow(Color.Black, Offset(0f, 2f), blurRadius = 6f)
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x99000000))
                        .onPointerEvent(PointerEventType.Enter) { overLine = true }
                        .onPointerEvent(PointerEventType.Exit) { overLine = false }
                        // a click beside the words is still on the line, not the video
                        .pointerInput(Unit) { detectTapGestures {} }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val highlight = lookup?.takeIf { it.lineIndex == lineIndex && it.result != null && it.result.matchLength > 0 }
                        ?.let { it.start until it.start + it.result!!.matchLength }
                    val japaneseAlpha by animateFloatAsState(if (peeking) 0f else 1f, label = "japaneseAlpha")
                    val hovered = underPointer?.takeIf { pinned && !peeking }?.let { wordAt(cue.text, it) ?: it..it }
                        ?.takeIf { highlight == null || it.first !in highlight }
                    var lastHovered by remember(lineIndex) { mutableStateOf<IntRange?>(null) }
                    if (hovered != null) lastHovered = hovered
                    val hoverAlpha by animateFloatAsState(if (hovered != null) 1f else 0f, tween(HOVER_FADE_MS), label = "pinnedHover")
                    TappableText(
                        text = cue.text,
                        wordStyles = subtitleStyles(cue.text, overVideo = true),
                        highlightColor = Color.White.copy(alpha = 0.18f),
                        highlight = highlight,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = textSize.sp,
                            lineHeight = 1.3.em,
                            textAlign = TextAlign.Center,
                            color = Color.White,
                            shadow = shadow,
                        ),
                        onTap = {
                            pinned = true
                            onLookup(lineIndex, cue.text, it)
                        },
                        onHold = { mouseHold = it },
                        onSelect = { start, end ->
                            pinned = true
                            onSelect(lineIndex, cue.text, start, end)
                        },
                        onHover = { index ->
                            underPointer = index
                            if (index != null && !peeking && !pinned) onLookup(lineIndex, cue.text, index)
                        },
                        wordStart = { index -> wordAt(cue.text, index)?.first },
                        hint = hovered ?: lastHovered,
                        hintColor = Color.White.copy(alpha = PINNED_HOVER_ALPHA),
                        hintAlpha = hoverAlpha,
                        modifier = Modifier.graphicsLayer { alpha = japaneseAlpha },
                    )
                    // while peeking, the Japanese stays laid out (invisible) under the English, and the
                    // line's backing grows to fit whichever is bigger
                    if (peeking) {
                        BasicText(
                            translation ?: when {
                                secondary != null -> tr("Nothing here in your peek language")
                                app.settings.peekLanguage == null -> PEEK_OFF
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
}

/** While a word's pinned over the video, how strong the pill behind another under the pointer is, and its fade. */
private const val PINNED_HOVER_ALPHA = 0.14f
private const val HOVER_FADE_MS = 120

/** -Dmizune.stats: prints frames drawn per second, to check nothing is dropped between mpv and Compose. */
private object FrameStats {
    private var windowStart = 0L
    private var count = 0
    private var lastSerial = 0L
    private var skipped = 0L

    fun drawn(serial: Long) {
        if (serial == lastSerial) return
        if (lastSerial > 0) skipped += serial - lastSerial - 1
        lastSerial = serial
        count++
        val now = System.nanoTime()
        if (now - windowStart > 1_000_000_000L) {
            if (windowStart > 0) println("drawn $count fps, frames never drawn so far: $skipped")
            windowStart = now
            count = 0
        }
    }
}
