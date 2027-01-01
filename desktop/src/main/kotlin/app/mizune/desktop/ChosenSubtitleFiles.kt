package app.mizune.desktop

import app.mizune.ui.tr
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.sources.VideoQuery
import app.mizune.subs.sync.SyncReference
import app.mizune.servers.Opening
import app.mizune.ui.MenuAction
import app.mizune.ui.MenuGroup
import app.mizune.ui.MenuNote
import app.mizune.ui.SubtitleSources
import app.mizune.ui.chooseLocal
import app.mizune.ui.rememberSubtitlePackPicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What a subtitle source is asked about [video]: for a file, its show from its folders and its number beside the others there. */
internal fun videoQuery(app: DesktopApp, video: Video, duration: Double): VideoQuery = when (video) {
    is ServerVideo -> VideoQuery.server(video.item).let { if (duration > 0) it.copy(duration = duration) else it }
    is LocalVideo -> {
        val root = app.settings.libraryRoot?.let { File(it).absoluteFile }
        val folders = generateSequence(video.file.absoluteFile.parentFile) { it.parentFile }
            .takeWhile { it != root && it.parentFile != null }
            .take(3)
            .map { it.name }
            .toList()
        val siblings = video.file.parentFile?.let(::videosIn).orEmpty().map { it.name }
        VideoQuery.local(video.file.name, folders, siblings).copy(duration = duration)
    }
}

/**
 * [session]'s video's timing, to line a chosen file up with: a track of its own, or else its
 * sound. Slow the first time a video's sound is listened to: call it off the UI thread.
 */
internal fun syncReference(app: DesktopApp, session: PlayerSession): () -> SyncReference.Timing? = {
    SyncReference.of(session.tracks.value) {
        (session.opening.value as? Opening.Ready)?.source?.let { app.videoSpeech(session.video, it) }
    }
}

/**
 * [session]'s video's speech, from its sound alone: what any of its tracks, the video's own
 * included, is lined up with, as another track may be off too. Slow the first time.
 */
internal fun speechReference(app: DesktopApp, session: PlayerSession): () -> SyncReference.Timing? = {
    (session.opening.value as? Opening.Ready)?.source?.let { app.videoSpeech(session.video, it) }?.let(SyncReference::Timing)
}

/**
 * Once [session]'s subtitles are read: when none is in the language studied, looks through the
 * subtitle sources for one, once a video. What's found is studied, and then [tell] hears of it, as
 * it does of each source looked on and of finding nothing.
 */
internal suspend fun findChosenSubtitles(app: DesktopApp, session: PlayerSession, tell: (SubtitleSources.Finding) -> Unit) {
    val sources = app.subtitleSources
    if (sources.sources.isEmpty()) return
    val target = app.settings.targetLanguage
    if (session.tracks.value.any { SubtitleFiles.isLanguage(it, target) }) return
    // the length tells a file for this cut from one for another
    val duration = withTimeoutOrNull(15_000) { session.duration.first { it > 0 } } ?: 0.0
    val query = videoQuery(app, session.video, duration)
    withContext(Dispatchers.IO) {
        sources.find(session.video.key, query, syncReference(app, session)) { finding ->
            if (finding is SubtitleSources.Finding.Found) session.addChosen(finding.track)
            tell(finding)
        }
    }
}

/** The player menu's group for subtitle files: choosing one from the computer, searching each source, and taking a chosen one away. */
@Composable
internal fun ColumnScope.SubtitleFileItems(app: DesktopApp, session: PlayerSession, scope: CoroutineScope, onUseSource: () -> Unit) {
    val chosen by session.chosen.collectAsState()
    val sources = app.subtitleSources
    val packPicker = rememberSubtitlePackPicker(DesktopSignInViews)
    var problem by remember(session) { mutableStateOf<String?>(null) }
    problem?.let { MenuNote(it) }
    MenuAction(tr("Choose a file…")) {
        val start = (session.video as? LocalVideo)?.file?.parentFile
        val file = chooseSubtitleFile(start) ?: return@MenuAction
        problem = tr("Lining up {0}…", file.name)
        scope.launch {
            problem = packPicker.chooseLocal(
                sources, session, file.name,
                query = { videoQuery(app, session.video, session.duration.value) },
                open = file::inputStream,
                reference = syncReference(app, session),
            ) { session.addChosen(it) }
        }
    }
    MenuAction(tr("Use a source…"), onClick = onUseSource)
    if (chosen.isNotEmpty()) MenuGroup(tr("Added files"))
    chosen.forEach { name ->
        MenuAction(name, tr("Remove")) {
            session.removeChosen(name)
            scope.launch(Dispatchers.IO) { sources.unchoose(session.video.key, name) }
        }
    }
}
