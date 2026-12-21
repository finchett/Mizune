package app.mizune.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween

import android.net.Uri
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.runtime.produceState
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.mizune.App
import app.mizune.PlayerVideo
import app.mizune.player.PlayerSession
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.sources.VideoQuery
import app.mizune.subs.sync.SyncReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What a subtitle source is asked about [video]: for a file, its show from its folders and its number beside the others there. */
internal fun videoQuery(video: PlayerVideo, duration: Double): VideoQuery = when (video) {
    is PlayerVideo.Server -> VideoQuery.server(video.copy.item).let { if (duration > 0) it.copy(duration = duration) else it }
    is PlayerVideo.Local -> VideoQuery.local(
        video.file.name,
        video.folders.reversed().map { it.name },
        video.siblings.filter { it.isVideo }.map { it.name },
    ).copy(duration = duration)
}

/**
 * [video]'s timing, to line a chosen file up with: a track of its own, or else its sound. Slow
 * the first time a video's sound is listened to: call it off the main thread.
 */
internal fun syncReference(app: App, session: PlayerSession, video: PlayerVideo): () -> SyncReference.Timing? = {
    SyncReference.of(session.tracks.value, session.chosen.value) { app.videoSpeech(video, session.source) }
}

/**
 * [video]'s speech, from its sound alone: what any of its tracks, the video's own included, is
 * lined up with, as another track may be off too. Slow the first time.
 */
internal fun speechReference(app: App, session: PlayerSession, video: PlayerVideo): () -> SyncReference.Timing? = {
    app.videoSpeech(video, session.source)?.let(SyncReference::Timing)
}

/**
 * Once [session]'s subtitles are read: when none is in the language studied, looks through the
 * subtitle sources for one, once a video. What's found is studied, and then [tell] hears of it, as
 * it does of each source looked on and of finding nothing.
 */
internal suspend fun findChosenSubtitles(app: App, session: PlayerSession, video: PlayerVideo, tell: (SubtitleSources.Finding) -> Unit) {
    val sources = app.subtitleSources
    if (sources.sources.isEmpty()) return
    val target = app.prefs.targetLanguage
    if (session.tracks.value.any { SubtitleFiles.isLanguage(it, target) }) return
    // the length tells a file for this cut from one for another
    val duration = withTimeoutOrNull(15_000) { session.duration.first { it > 0 } } ?: 0.0
    val query = videoQuery(video, duration)
    withContext(Dispatchers.IO) {
        sources.find(video.key, query, syncReference(app, session, video)) { finding ->
            if (finding is SubtitleSources.Finding.Found) session.addChosen(finding.track)
            tell(finding)
        }
    }
}

/**
 * The options card's subtitle files: those chosen for [video], a file to choose from the phone, and
 * a picker for searching and adding sources.
 */
@Composable
internal fun subtitleFileChoices(app: App, session: PlayerSession, video: PlayerVideo, timingScope: CoroutineScope): SubtitleFileChoices {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources = app.subtitleSources
    val chosen by session.chosen.collectAsState()
    var problem by remember(session) { mutableStateOf<String?>(null) }
    var usingSource by remember { mutableStateOf(false) }

    // subtitle files have no type Android knows them all by, so any file can be picked, and its name says
    val packPicker = rememberSubtitlePackPicker(PhoneSignInViews)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        problem = "Lining it up with the video…"
        scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching { displayName(context, uri) }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitles.srt"
            }
            problem = packPicker.chooseLocal(
                sources, session, name,
                query = { videoQuery(video, session.duration.value) },
                open = { context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot open file") },
                reference = syncReference(app, session, video),
            ) { session.addChosen(it) }
        }
    }

    if (usingSource) {
        val query = remember(video) { videoQuery(video, session.duration.value) }
        CompositionLocalProvider(LocalMenuRowHeight provides 48.dp) {
            UseSubtitleSourceDialog(
                sources, query, session, PhoneSignInViews,
                selectionScope = timingScope,
                reference = syncReference(app, session, video),
                studyLanguage = app.prefs.targetLanguage,
                translationLanguage = app.prefs.peekLanguage,
                onTrack = session::addChosen,
                onDismiss = { usingSource = false },
            )
        }
    }

    return SubtitleFileChoices(
        chosen = chosen,
        problem = problem,
        onChoose = { pick.launch(arrayOf("*/*")) },
        onUseSource = { usingSource = true },
        onRemove = { name ->
            session.removeChosen(name)
            scope.launch(Dispatchers.IO) { sources.unchoose(video.key, name) }
        },
    )
}

private fun displayName(context: android.content.Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

/** The options card's Timing field: the tracks shown, each as it came or as it was lined up, and the strip under the study track. */
@Composable
internal fun timingChoices(app: App, session: PlayerSession, video: PlayerVideo, scope: CoroutineScope): TimingChoices? {
    val sources = app.subtitleSources
    val key = session.timingKey
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val rows = listOfNotNull(
        primary?.let { timingRow(sources, key, session, it) },
        secondary?.let { timingRow(sources, key, session, it, waitsFor = primary) },
    )
    if (rows.isEmpty()) return null
    val study = rows.first()
    val listening = study.action == TimingRow.Action.Stop
    return TimingChoices(
        rows = rows,
        summary = timingStatus(sources, session, primary, secondary),
        onAction = { row ->
            when (row.action) {
                TimingRow.Action.LineUp, TimingRow.Action.SyncToStudy, TimingRow.Action.TryAgain -> scope.launch {
                    val withStudy = row.track === primary
                    lineUpShown(sources, session, primary, secondary.takeIf { withStudy || it === row.track }, speechReference(app, session, video), withPrimary = withStudy)
                }
                TimingRow.Action.Stop -> sources.stop(key, session.original(row.track).name)
                TimingRow.Action.Undo -> undoLineUp(sources, session, row.track)
                null -> Unit
            }
        },
        strip = {
            LaunchedEffect(key) { sources.seen(key) }
            val offset by session.offset.collectAsState()
            val position by session.position.collectAsState()
            val speech by produceState<FloatArray?>(null, video, study.detail) {
                value = withContext(Dispatchers.IO) { app.cachedSpeech(video) }
            }
            SpeechStrip(
                speech = speech,
                before = session.original(study.track).cues,
                correction = study.correction,
                offset = offset,
                position = position,
                listening = listening,
                onNudge = { session.setOffset(session.offset.value + it) },
                modifier = Modifier.clip(RoundedCornerShape(6.dp)),
            )
        },
    )
}

/** Progress and result for the current subtitle selection. */
@Composable
internal fun LinedUpNote(app: App, session: PlayerSession, modifier: Modifier = Modifier) {
    val sources = app.subtitleSources
    val key = session.timingKey
    val said = sources.announcement(key)
    LaunchedEffect(said) {
        if (said != null) {
            kotlinx.coroutines.delay((8_000L - (System.currentTimeMillis() - said.at)).coerceAtLeast(0))
            if (sources.announcement(key) === said) sources.dismiss(key)
        }
    }
    val scheme = MaterialTheme.colorScheme
    Crossfade(said, modifier.animateContentSize(tween(220)), animationSpec = tween(180)) { announcement ->
        if (announcement != null) {
            androidx.compose.material3.Surface(shape = RoundedCornerShape(12.dp), color = scheme.surfaceVariant) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(announcement.text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                    if (announcement.canUndo) {
                        androidx.compose.material3.TextButton(onClick = {
                            session.tracks.value.firstOrNull { session.original(it).name == announcement.track }?.let { undoLineUp(sources, session, it) }
                            sources.dismiss(key)
                        }) { Text("Undo") }
                    }
                }
            }
        }
    }
}
