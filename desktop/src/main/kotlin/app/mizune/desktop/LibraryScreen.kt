package app.mizune.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import app.mizune.library.NaturalOrder
import app.mizune.library.Progress
import app.mizune.library.RecentVideos
import app.mizune.library.Titles
import app.mizune.library.isVideoName
import app.mizune.ui.CopyIcon
import app.mizune.ui.FolderMark
import app.mizune.ui.GoToFolderIcon
import app.mizune.ui.MenuChoice
import app.mizune.ui.ProgressLine
import app.mizune.ui.ProgressSlices
import app.mizune.ui.RemoveIcon
import app.mizune.ui.ResetIcon
import app.mizune.ui.RevealIcon
import app.mizune.ui.StartIcon
import app.mizune.ui.TickIcon
import app.mizune.ui.WatchedMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import app.mizune.ui.SectionLabel

/**
 * A folder in the listing: its [videos], seasons and all, how many are [watched], and how far through each one, in
 * order, a group for its own videos and one for each season ([shares]).
 */
private data class Folder(val dir: File, val videos: Int, val cover: File?, val watched: Int, val shares: List<List<Float>>)
private data class Listing(val folders: List<Folder>, val videos: List<File>)

/** A video stopped partway, to pick up again: its show (null for one at the top), name, and how far in. */
private data class Resume(val video: File, val show: String?, val title: String, val left: String, val progress: Float)

/**
 * What a large picture shows: a [video], under its show's [title], with the episode as [detail]
 * if there's more than one. [left] and [progress] once it's been started, to Resume; else to Play.
 */
private data class Picture(val video: File, val title: String, val detail: String?, val left: String?, val progress: Float)

private fun Resume.picture() = Picture(video, show ?: title, show?.let { title }, left, progress)

/**
 * A folder's large picture: the video in it stopped partway most lately, seasons and all, or
 * else the first of its own not yet watched, or its first. Null for a folder of folders alone.
 */
private fun pictureOf(app: DesktopApp, folder: File): Picture? {
    val settings = app.settings
    val own = videosIn(folder)
    val stopped = settings.recent.asSequence().map(::File).firstOrNull {
        it.path.startsWith(folder.path + File.separator) && it.isFile &&
            settings.position(it.absolutePath) > 0 && settings.duration(it.absolutePath) > 0
    }
    val video = stopped ?: own.firstOrNull { !settings.watched(it.absolutePath) } ?: own.firstOrNull() ?: return null
    val parent = video.parentFile
    val episode = RecentVideos.title(video.name, videosIn(parent).map { it.name }, settings.tidyNames)
    // a season's episode says which season it's in
    val detail = if (parent != folder) "${settings.title(parent.name)} · $episode" else episode
    val path = video.absolutePath
    val title = settings.title(folder.name)
    return Picture(
        video, title, detail.takeIf { it != title },
        left = stopped?.let { RecentVideos.timeLeft(settings.duration(path) - settings.position(path)) },
        progress = if (stopped != null) settings.progress(path) else 0f,
    )
}

private fun videosIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isFile && !it.isHidden && isVideoName(it.name) }
        .sortedWith(compareBy(NaturalOrder) { it.name })

/** The video after [video] in its folder, in the order the library lists them, or null for the last one. */
fun nextVideo(video: File): File? {
    val videos = video.parentFile?.let(::videosIn).orEmpty()
    val index = videos.indexOfFirst { it.name == video.name }
    return if (index < 0) null else videos.getOrNull(index + 1)
}

private fun list(folder: File, settings: Settings): Listing {
    val folders = folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }
        .sortedWith(compareBy(NaturalOrder) { it.name })
        .map { dir ->
            // a show split into seasons counts them all, a group each
            val own = videosIn(dir)
            val groups = (listOf(own) + foldersIn(dir).map { videosUnder(it, depth = 2) }).map { group -> group.map { it.absolutePath } }
            val paths = groups.flatten()
            Folder(
                dir, paths.size, own.firstOrNull() ?: coverIn(dir),
                watched = paths.count(settings::watched),
                shares = groups.map { group -> group.map { Progress.share(settings.position(it), settings.duration(it), settings.watched(it)) } },
            )
        }
    return Listing(folders, videosIn(folder))
}

/** The videos stopped partway that are still in the library, newest first, the last one of each folder only. */
private fun stopped(app: DesktopApp, root: File): List<Resume> {
    val settings = app.settings
    return settings.recent.asSequence()
        .filter { settings.position(it) > 0 && settings.duration(it) > 0 }
        .map(::File)
        .filter { it.isFile && it.path.startsWith(root.path + File.separator) }
        // a show is picked up where it was last left, not at each episode stopped along the way; videos at the top stand alone
        .distinctBy { if (it.parentFile == root) it else it.parentFile }
        .map { video ->
            val parent = video.parentFile
            val title = RecentVideos.title(video.name, videosIn(parent).map { it.name }, settings.tidyNames)
            val path = video.absolutePath
            Resume(
                video = video,
                show = RecentVideos.show(settings.title(parent.name).takeIf { parent != root }, title),
                title = title,
                left = RecentVideos.timeLeft(settings.duration(path) - settings.position(path)),
                progress = settings.progress(path),
            )
        }
        .toList()
}

/** The videos in [folder] and the folders under it, at most [depth] levels down, as a show split into seasons has. */
private fun videosUnder(folder: File, depth: Int = 3): List<File> =
    if (depth == 0) emptyList() else videosIn(folder) + foldersIn(folder).flatMap { videosUnder(it, depth - 1) }

private fun foldersIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }.sortedWith(compareBy(NaturalOrder) { it.name })

/** The first video in [folder]'s subfolders, for a show split into seasons, looking at most [depth] levels down. */
private fun coverIn(folder: File, depth: Int = 3): File? {
    if (depth == 0) return null
    return folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }
        .sortedWith(compareBy(NaturalOrder) { it.name })
        .firstNotNullOfOrNull { dir -> videosIn(dir).firstOrNull() ?: coverIn(dir, depth - 1) }
}

/** The library root, and the folder being shown (the root unless [folder] is inside it). */
private fun locate(app: DesktopApp, folder: File?): Pair<File?, File?> {
    val root = app.settings.libraryRoot?.let(::File)?.takeIf { it.isDirectory }
    val current = folder?.takeIf { root != null && it.isDirectory && it.path.startsWith(root.path) } ?: root
    return root to current
}

/**
 * Header content: the way back up from the folder being shown (the library, then each folder
 * above this one), and Settings. The folder's own name is the page title, so it isn't repeated.
 */
@Composable
fun LibraryHeader(
    app: DesktopApp,
    folder: File?,
    onOpenFolder: (File) -> Unit,
    onOpenSettings: () -> Unit,
    onRestartToUpdate: () -> Unit = {},
) {
    val (root, current) = locate(app, folder)
    // over the large picture, everything in the bar is light
    val onPicture = app.pictureUnderHeader != null
    val color = if (onPicture) Color.White.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant
    val hover = if (onPicture) Color.White else MaterialTheme.colorScheme.onSurface
    val above = generateSequence(current?.takeIf { it != root }?.parentFile) { it.parentFile?.takeIf { _ -> it != root } }
        .takeWhile { root != null && it.path.startsWith(root.path) }
        .toList().reversed()
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            // at the top there's nothing to go back up to; where no traffic lights fill the
            // corner, it says where you are instead of standing empty
            if (above.isEmpty() && ownsFrame) {
                Text(
                    "Library",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (onPicture) Color.White else MaterialTheme.colorScheme.onSurface,
                )
            }
            above.forEachIndexed { i, dir ->
                if (i > 0) Text("/", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                TextAction(
                    if (dir == root) "Library" else app.settings.title(dir.name),
                    onClick = { onOpenFolder(dir) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                    hoverColor = hover,
                )
            }
        }
        if (app.settings.updatesInHeader) UpdatePill(app, onRestartToUpdate, Modifier.padding(end = 6.dp))
        IconAction(onClick = onOpenSettings, color = color, hoverColor = hover) { SettingsCog(it) }
    }
}

/** Everything below the header: the folder's contents, or a way to choose the library folder. */
@Composable
fun LibraryBody(app: DesktopApp, folder: File?, onOpenFolder: (File) -> Unit, onOpenVideo: (File) -> Unit) {
    val (root, current) = locate(app, folder)
    if (current == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your library", style = MaterialTheme.typography.headlineMedium)
                Text("Pick the folder that holds your videos.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        chooseFolder(null)?.let {
                            app.settings.updateLibraryRoot(it.path)
                            onOpenFolder(it)
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    elevation = null,
                ) { Text("Choose folder", style = MaterialTheme.typography.labelLarge) }
            }
        }
    } else {
        // a word at the foot for a moment, after something that has nothing else to show for it
        var toast by remember { mutableStateOf<Toast?>(null) }
        var said by remember { mutableStateOf("") }
        LaunchedEffect(toast) {
            if (toast != null) {
                delay(TOAST_MS)
                toast = null
            }
        }
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalToast provides { text -> said = text; toast = Toast() }) {
                FolderContents(app, current, atRoot = current == root, onOpenFolder, onOpenVideo)
            }
            AnimatedVisibility(
                toast != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            ) {
                Text(
                    said,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f), RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** One showing of a toast: a new one each time, so saying the same thing twice shows it again. */
private class Toast

private const val TOAST_MS = 1600L

/** Shows a word at the foot of the library for a moment. */
private val LocalToast = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
private fun FolderContents(
    app: DesktopApp,
    folder: File,
    atRoot: Boolean,
    onOpenFolder: (File) -> Unit,
    onOpenVideo: (File) -> Unit,
) {
    var listing by remember(folder) { mutableStateOf<Listing?>(null) }
    // listed again when a menu changes what's watched, for the folders' counts
    LaunchedEffect(folder, app.settings.progressChanges) { listing = withContext(Dispatchers.IO) { list(folder, app.settings) } }
    // only at the top of the library, where you land when you open the app
    var resume by remember(folder) { mutableStateOf(emptyList<Resume>()) }
    // below the top, with large pictures, the folder's own
    var own by remember(folder) { mutableStateOf<Picture?>(null) }
    val pictures = app.settings.largePictures
    // the grid waits for the first look, so Continue watching doesn't push the folders down after they're drawn
    var looked by remember(folder) { mutableStateOf(!atRoot && !pictures) }
    val recent = app.settings.recent
    val wanted = atRoot && app.settings.continueWatching
    LaunchedEffect(folder, recent, wanted, pictures, app.settings.progressChanges) {
        resume = if (wanted) withContext(Dispatchers.IO) { stopped(app, folder) } else emptyList()
        own = if (!atRoot && pictures) withContext(Dispatchers.IO) { pictureOf(app, folder) } else null
        looked = true
    }
    val shown = listing ?: return
    if (!looked) return
    // the library's own folder by its name too, as every folder below it is; the header says Library
    val title = app.settings.title(folder.name).ifEmpty { "Your library" }
    val tidy = app.settings.tidyNames
    val videoTitles = remember(shown, tidy) {
        if (tidy) Titles.episodes(shown.videos.map { it.name }) else shown.videos.map { it.nameWithoutExtension }
    }
    // under a header laid over the page, the page starts below it
    val overlay = LocalHeaderOverlay.current
    // at the top, the last video left, in place of the first of Continue watching; below, the folder's own
    val picture = if (atRoot) resume.firstOrNull()?.takeIf { pictures }?.picture() else own
    val row = if (atRoot && picture != null) resume.drop(1) else resume
    if (shown.folders.isEmpty() && shown.videos.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 28.dp + overlay, bottom = 28.dp)) {
            PageTitle(title, null)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No videos here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Continue watching fills one row, so the grid's column count is worked out the way GridCells.Adaptive does it
        val columns = with(LocalDensity.current) {
            val spacing = 20.dp.roundToPx()
            maxOf((maxWidth.roundToPx() - 64.dp.roundToPx() + spacing) / (232.dp.roundToPx() + spacing), 1)
        }
        val grid = rememberLazyGridState()
        // Compare the folder's videos, without rearranging episodes.
        val onScreen by remember(grid) {
            derivedStateOf { grid.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } }
        }
        val scores = rememberFolderScores(app, LocalKnownWords.current, shown.videos) { it.path in onScreen }
        val closest by remember(folder, app) {
            derivedStateOf {
                val done = scores.mapNotNull { (video, score) -> score.percent?.let { video to it } }.toMap()
                if (done.size < 2) null else closestVideo(done, app.settings.comprehensionTarget)
            }
        }
        // about half the window, but never so short it's a strip or so tall the grid's out of sight
        val pictureHeight = (maxHeight * 0.56f).coerceIn(300.dp, 620.dp)
        // the header goes clear while the picture is under it, and solid once it has scrolled away
        val clearOfHeader = with(LocalDensity.current) { (pictureHeight - HeaderHeight).roundToPx() }
        val under by remember(picture != null, clearOfHeader) {
            derivedStateOf { picture != null && grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset < clearOfHeader }
        }
        LaunchedEffect(under) {
            if (under) app.pictureUnderHeader = folder else if (app.pictureUnderHeader == folder) app.pictureUnderHeader = null
        }
        DisposableEffect(folder) { onDispose { if (app.pictureUnderHeader == folder) app.pictureUnderHeader = null } }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(232.dp),
            modifier = Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = if (picture != null) 0.dp else 28.dp + overlay, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (picture != null) {
                item(key = "picture:" + picture.video.path, span = { GridItemSpan(maxLineSpan) }) {
                    LargePicture(app, picture, pictureHeight, onOpenVideo, onGoToFolder = if (atRoot) onOpenFolder else null)
                }
            } else {
                item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
                    PageTitle(title, listOfNotNull(
                        count(shown.folders.size, "folder"),
                        count(shown.videos.size, "video"),
                    ).joinToString(" · "))
                }
            }
            if (row.isNotEmpty()) {
                item(key = "continue", span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Continue watching", Modifier.padding(top = 4.dp)) }
            }
            // the same card as any video, so it sits in the grid's rhythm; it plays from where it stopped
            items(row.take(columns), key = { "resume:" + it.video.path }) { item ->
                LibraryCard(
                    app = app,
                    thumbnailOf = item.video,
                    scoreMark = { rememberComprehension(app, LocalKnownWords.current, item.video)?.let { ScoreMark(it) } },
                    leftOff = true,
                    badge = null,
                    progress = item.progress,
                    title = item.show ?: item.title,
                    subtitle = item.show?.let { "${item.title} · ${item.left}" } ?: item.left,
                    onClick = { onOpenVideo(item.video) },
                    menu = { close -> VideoMenu(app, item.video, close, onOpenVideo, onGoToFolder = onOpenFolder) },
                )
            }
            // labelled groups only when there are two kinds to tell apart, Continue watching among them
            val kinds = listOf(resume.isNotEmpty(), shown.folders.isNotEmpty(), shown.videos.isNotEmpty()).count { it }
            if (kinds > 1 && shown.folders.isNotEmpty()) {
                item(key = "folders", span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Folders", Modifier.padding(top = 10.dp)) }
            }
            items(shown.folders, key = { it.dir.path }) { item ->
                LibraryCard(
                    app = app,
                    thumbnailOf = item.cover,
                    badge = null,
                    progress = 0f,
                    shares = item.shares,
                    watched = item.videos > 0 && item.watched >= item.videos,
                    title = app.settings.title(item.dir.name),
                    subtitle = Progress.folderDetail(item.videos, if (app.settings.showProgress) item.watched else 0),
                    onClick = { onOpenFolder(item.dir) },
                    menu = { close ->
                        Choice("Mark all as watched", close, { TickIcon(it) }) { videosUnder(item.dir).forEach { app.settings.markWatched(it.absolutePath) } }
                        Choice("Clear progress", close, { ResetIcon(it) }) { videosUnder(item.dir).forEach { app.settings.clearProgress(it.absolutePath) } }
                        FileMenu(item.dir, close)
                    },
                    folder = true,
                )
            }
            if (kinds > 1 && shown.videos.isNotEmpty()) {
                item(key = "videos", span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Videos", Modifier.padding(top = 10.dp)) }
            }
            // numbered by place in the folder: names carry too many other numbers (1080p, 10bit) to guess from
            itemsIndexed(shown.videos, key = { _, video -> video.path }) { index, video ->
                LibraryCard(
                    app = app,
                    thumbnailOf = video,
                    scoreMark = {
                        scores[video]?.let {
                            ScoreMark(it, if (closest == video) app.settings.comprehensionTarget else null)
                        }
                    },
                    // a title that already says which episode it is needs no place number beside it
                    badge = if (app.settings.episodeNumbers && !namesEpisode(videoTitles[index])) "${index + 1}" else null,
                    progress = remember(video, app.settings.progressChanges) { app.settings.progress(video.absolutePath) },
                    watched = remember(video, app.settings.progressChanges) { app.settings.watched(video.absolutePath) },
                    title = videoTitles[index],
                    subtitle = null,
                    onClick = { onOpenVideo(video) },
                    menu = { close -> VideoMenu(app, video, close, onOpenVideo) },
                )
            }
        }
    }
}

private val CardShadow = Color.Black.copy(alpha = 0.3f)

/**
 * A [Picture] across the whole width at the top of the page and under the header bar: the frame
 * where it stopped (or its own), its name, how far in, and Resume or Play. A click anywhere plays it.
 */
@Composable
private fun LargePicture(
    app: DesktopApp,
    item: Picture,
    height: Dp,
    onOpenVideo: (File) -> Unit,
    onGoToFolder: ((File) -> Unit)?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var menuAt by remember { mutableStateOf(Offset.Zero) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // on hover the frame leans in, barely and slowly, and Resume firms up; nothing lights up
    val zoom by animateFloatAsState(if (hovered) 1.012f else 1f, tween(1200, easing = FastOutSlowInEasing), label = "zoom")
    val fill by animateFloatAsState(if (hovered) 1f else 0.92f, tween(400), label = "resume")
    Box(
        Modifier
            // edge to edge, out through the grid's side padding
            .layout { measurable, constraints ->
                val extra = 64.dp.roundToPx()
                val width = constraints.maxWidth + extra
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
            }
            .fillMaxWidth().height(height)
            .background(Color(0xFF1B1A18))
            .clipToBounds()
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = { onOpenVideo(item.video) })
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            menuAt = event.changes.first().position
                            menuOpen = true
                        }
                    }
                }
            },
    ) {
        // only the full-size frame: a card's small one looks soft this large, so it fades in once it's there
        val image = rememberLargeFrame(app, item.video)
        val shown by animateFloatAsState(if (image != null) 1f else 0f, tween(500), label = "frame")
        if (image != null) Image(
            image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown; scaleX = zoom; scaleY = zoom },
        )
        // shade under the header bar, so its buttons read on any frame, and under the words
        Box(Modifier.fillMaxWidth().height(120.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent))))
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.62f)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.66f)))),
        )
        rememberComprehension(app, LocalKnownWords.current, item.video)?.let {
            Box(Modifier.align(Alignment.TopEnd).padding(top = HeaderHeight + 32.dp, end = 32.dp)) { ScoreMark(it) }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 32.dp, end = 32.dp, bottom = 32.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.headlineLarge.copy(fontSize = 40.sp, lineHeight = 46.sp),
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.detail != null) {
                    Text(item.detail, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.88f), maxLines = 1)
                }
                if (item.left != null) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (app.settings.showProgress && app.settings.videoProgress) {
                        Box(Modifier.width(200.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.3f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(item.progress.coerceIn(0f, 1f)).background(Color.White))
                        }
                    }
                    Text(item.left, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.88f))
                }
            }
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = fill))
                    .clickable(interaction, indication = null, onClick = { onOpenVideo(item.video) })
                    .padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Canvas(Modifier.size(10.dp)) {
                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, Color(0xFF1B1A18))
                }
                Text(if (item.left != null) "Resume" else "Play", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = Color(0xFF1B1A18))
            }
        }
        Box(Modifier.align(Alignment.TopStart).offset { menuAt.round() }.size(0.dp)) {
            PlayerMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, width = 260.dp) {
                VideoMenu(app, item.video, { menuOpen = false }, onOpenVideo, onGoToFolder = onGoToFolder)
            }
        }
    }
}

/** The large frame from where [video] was left, once it's made. */
@Composable
private fun rememberLargeFrame(app: DesktopApp, video: File): ImageBitmap? {
    val version = app.thumbnails.versions[video.path]
    val position = app.settings.position(video.absolutePath)
    // one never started has its own frame, a fifth of the way in, as its card does
    LaunchedEffect(video, position) { app.thumbnails.requestLarge(video, position) }
    return remember(video, version) { app.thumbnails.large(video) }
}

@Composable
internal fun LibraryCard(
    app: DesktopApp,
    thumbnailOf: File?,
    badge: String?,
    progress: Float,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    scoreMark: (@Composable () -> Unit)? = null,
    folder: Boolean = false,
    // the frame from where it was left, not the video's own
    leftOff: Boolean = false,
    // what a right click offers, if anything, given a way to close it
    menu: (@Composable (close: () -> Unit) -> Unit)? = null,
    // a tick in the corner; for a folder, every video in it
    watched: Boolean = false,
    // a folder's videos, a slice each and a group a season, in place of one line
    shares: List<List<Float>>? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // where a right click was, for the menu to open there; kept after it closes, so it fades out in place
    var menuOpen by remember { mutableStateOf(false) }
    var menuAt by remember { mutableStateOf(Offset.Zero) }
    // ringed while its menu is open too, so it's clear what the menu is for
    val ring by animateColorAsState(if (hovered || menuOpen) scheme.primary else scheme.primary.copy(alpha = 0f), tween(120), label = "ring")
    Column(
        Modifier.hoverable(interaction).clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .then(if (menu == null) Modifier else Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            menuAt = event.changes.first().position
                            menuOpen = true
                        }
                    }
                }
            }),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                // a gentle shadow, lifting the picture off the page
                .shadow(6.dp, shape, ambientColor = CardShadow, spotColor = CardShadow)
                .clip(shape).background(scheme.surfaceVariant)
                .border(1.5.dp, ring, shape),
            contentAlignment = Alignment.Center,
        ) {
            val image = thumbnailOf?.let { rememberThumbnail(app, it, leftOff) }
            if (image != null) {
                Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else if (folder) {
                FolderMark(scheme.onSurfaceVariant.copy(alpha = 0.55f))
            }
            if (menu != null) {
                // a point to hang the menu from where the click was, since a menu opens below its anchor
                Box(Modifier.align(Alignment.TopStart).offset { menuAt.round() }.size(0.dp)) {
                    PlayerMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, width = 260.dp) {
                        menu { menuOpen = false }
                    }
                }
            }
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        .background(scheme.background.copy(alpha = 0.82f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            // each kind of mark can be turned off in settings, or all of them
            val settings = app.settings
            if (watched && settings.showProgress && settings.progressChecks) {
                WatchedMark(Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
            if (settings.showProgress) when {
                // a folder watched all through says so with its tick alone
                shares != null -> if (settings.folderProgress && !watched && shares.any { group -> group.any { it > 0f } }) {
                    ProgressSlices(shares, Modifier.align(Alignment.BottomStart))
                }
                // a thin line along the foot of the frame: how far in, nothing more
                progress > 0f -> if (settings.videoProgress) ProgressLine(progress, Modifier.align(Alignment.BottomStart))
            }
            if (scoreMark != null) {
                // The progress track is 4.dp high and starts 7.dp above the edge.
                val progressTrackTop = 7.dp + 4.dp
                val inset = 8.dp
                Box(Modifier.align(Alignment.BottomEnd).padding(end = inset, bottom = progressTrackTop + inset)) {
                    scoreMark()
                }
            }
        }
        Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (hovered) scheme.primary else scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * What a right click on a video offers. [onGoToFolder] for one under Continue watching, which can be
 * taken out of it and found in its folder.
 */
@Composable
private fun VideoMenu(
    app: DesktopApp,
    video: File,
    close: () -> Unit,
    onOpenVideo: (File) -> Unit,
    onGoToFolder: ((File) -> Unit)? = null,
) {
    val path = video.absolutePath
    val partway = app.settings.position(path) > 0
    if (partway) Choice("Play from the start", close, { StartIcon(it) }) { app.settings.clearProgress(path); onOpenVideo(video) }
    if (!app.settings.watched(path)) Choice("Mark as watched", close, { TickIcon(it) }) { app.settings.markWatched(path) }
    if (partway || app.settings.watched(path)) Choice("Clear progress", close, { ResetIcon(it) }) { app.settings.clearProgress(path) }
    if (onGoToFolder != null) {
        Choice("Go to folder", close, { GoToFolderIcon(it) }) { onGoToFolder(video.parentFile) }
        Choice("Remove from row", close, { RemoveIcon(it) }) { app.settings.forgetRecent(path) }
    }
    FileMenu(video, close)
}

/** What a right click on any file or folder offers: finding it outside the app. */
@Composable
private fun FileMenu(file: File, close: () -> Unit) {
    val toast = LocalToast.current
    Choice(revealLabel, close, { RevealIcon(it) }) { reveal(file) }
    Choice("Copy path", close, { CopyIcon(it) }) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(file.absolutePath), null)
        toast("Path copied")
    }
}

/** A menu row, with its [icon] in front, that closes the menu as it does what it says. */
@Composable
private fun Choice(title: String, close: () -> Unit, icon: @Composable (Color) -> Unit, action: () -> Unit) =
    MenuChoice(title, selected = false, icon = icon) { close(); action() }

private val revealLabel = when {
    isMac -> "Show in Finder"
    isWindows -> "Show in Explorer"
    else -> "Open containing folder"
}

/** Shows [file] selected in its folder in the system's file manager; on Linux, which can't select, just opens the folder. */
private fun reveal(file: File) {
    val command = when {
        isMac -> listOf("open", "-R", file.absolutePath)
        isWindows -> listOf("explorer.exe", "/select,", file.absolutePath)
        else -> listOf("xdg-open", file.absoluteFile.parent)
    }
    runCatching { ProcessBuilder(command).start() }
}

/** The page's name, large and plain, with what's in it underneath. */
@Composable
private fun PageTitle(title: String, detail: String?) {
    Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrEmpty()) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun namesEpisode(title: String) = title.startsWith("Episode ") || Regex("""^S\d+ E\d+""").containsMatchIn(title)

private fun count(n: Int, noun: String) = when (n) {
    0 -> null
    1 -> "1 $noun"
    else -> "$n ${noun}s"
}

/**
 * A frame from [video]: its own, a fifth of the way in and kept, so it never shows how far you
 * got; or with [leftOff], where it was left now, for Continue watching.
 */
@Composable
private fun rememberThumbnail(app: DesktopApp, video: File, leftOff: Boolean = false): ImageBitmap? {
    val version = app.thumbnails.versions[video.path]
    val position = app.settings.position(video.absolutePath)
    LaunchedEffect(video, if (leftOff) position else null) {
        if (leftOff && position > 0) {
            app.thumbnails.requestLeftOff(video, position)
        } else if (app.thumbnails.cached(video) == null) {
            app.thumbnails.request(video, "20%")
        }
    }
    return remember(video, version) { app.thumbnails.cached(video, leftOff && position > 0) }
}

internal val ComprehensionScore.label: String get() = "$percent% known"

@Composable
internal fun ScoreMark(score: ComprehensionScore, closestTarget: Int? = null) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    if (score.percent == null) {
        // still being worked out: the badge's shape, pulsing, with no figure
        val pulse by rememberInfiniteTransition().animateFloat(
            0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse),
        )
        Text(
            "00% known",
            style = MaterialTheme.typography.labelMedium,
            color = Color.Transparent,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { contentDescription = "Working out known words" }
                .graphicsLayer { alpha = pulse }
                .background(Color.Black.copy(alpha = 0.76f), shape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
        return
    }
    val closest = closestTarget != null
    val description = buildString {
        if (closest) append("Closest to your $closestTarget% target. ")
        append("${score.percent}% known")
    }
    Text(
        if (closest) "Closest · ${score.percent}%" else score.label,
        style = MaterialTheme.typography.labelMedium,
        color = if (closest) scheme.onPrimary else Color.White,
        maxLines = 1,
        modifier = Modifier.clearAndSetSemantics { contentDescription = description }
            .background(if (closest) scheme.primary else Color.Black.copy(alpha = 0.76f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}
