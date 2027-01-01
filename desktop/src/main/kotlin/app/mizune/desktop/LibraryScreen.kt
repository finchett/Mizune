package app.mizune.desktop

import app.mizune.ui.tr
import app.mizune.ui.episodeLabel
import app.mizune.ui.namesEpisode
import app.mizune.ui.folderDetail
import app.mizune.ui.libraryContents
import app.mizune.ui.sectionTitle
import app.mizune.ui.timeRemaining
import app.mizune.ui.SERVER_ICONS_AT_START
import app.mizune.ui.Scrollbar
import app.mizune.ui.ScoreBadge
import app.mizune.ui.scoreExplanation
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.alpha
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
import app.mizune.servers.Card
import app.mizune.servers.ItemType
import app.mizune.servers.LocalShow
import app.mizune.servers.NextVideo
import app.mizune.servers.Playing
import app.mizune.servers.Section
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKeys
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerPlace
import app.mizune.servers.mergeContinueWatching
import app.mizune.servers.seasonNumber
import app.mizune.servers.serverStops
import app.mizune.servers.share
import app.mizune.ui.CopyIcon
import app.mizune.ui.FolderMark
import app.mizune.ui.GoToFolderIcon
import app.mizune.ui.LoadPlayedHere
import app.mizune.ui.LoadServerChildren
import app.mizune.ui.LoadShowNumbering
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
import app.mizune.ui.ServiceMark

/**
 * A folder in the listing: its [videos], seasons and all, how many are [watched], and how far through each one, in
 * order, a group for its own videos and one for each season ([shares]).
 */
private data class Folder(val dir: File, val videos: Int, val cover: File?, val watched: Int, val shares: List<List<Float>>)
private data class Listing(val folders: List<Folder>, val videos: List<File>)

/**
 * A video stopped partway, to pick up again: its show (null for one at the top), name, and how far
 * in. [of] is the folder of its show, or that its server's show is merged with, so that it's only
 * picked up once; [faded] while its media server can't be reached.
 */
private data class Resume(
    val video: Video,
    val show: String?,
    val title: String,
    val left: Double,
    val progress: Float,
    val of: String? = null,
    val faded: Boolean = false,
)

/**
 * What a large picture shows: a [video], under its show's [title], with the episode as [detail]
 * if there's more than one. [left] and [progress] once it's been started, to Resume; else to Play.
 */
private data class Picture(val video: Video, val title: String, val detail: String?, val left: Double?, val progress: Float)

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
    val episode = RecentVideos.title(video.name, videosIn(parent).map { it.name }, settings.tidyNames, ::episodeLabel)
    // a season's episode says which season it's in
    val detail = if (parent != folder) "${settings.title(parent.name)} · $episode" else episode
    val path = video.absolutePath
    val title = settings.title(folder.name)
    return Picture(
        LocalVideo(video), title, detail.takeIf { it != title },
        left = stopped?.let { settings.duration(path) - settings.position(path) },
        progress = if (stopped != null) settings.progress(path) else 0f,
    )
}

/**
 * The video after [video]: the next one in its folder, in the order the library lists them, or for
 * an episode of a show that a media server has, the next of the show as its pages list it, on into
 * the next season. Null for the last one, and for a server's film. It may ask the servers, so call
 * it off the UI thread.
 */
internal fun nextVideo(app: DesktopApp, video: Video): Video? = when (video) {
    is LocalVideo -> {
        val show = showFolder(app, video.file)
        val pages = showPages(app)
        val copies = show?.let { pages.loadShowMatches(showsToMatch(app))[it] }.orEmpty()
        val next = if (copies.isEmpty()) null else pages.nextInShow(show, copies, Playing.Local(video.file, video.file.parentFile))
        // a file the show's pages don't list goes on through its folder
        if (next == null) nextFile(video.file) else next.video?.video()
    }
    is ServerVideo -> showPages(app).nextEpisode(ServerCopy(video.account, video.item)) { showsToMatch(app) }?.video()
}

private fun NextVideo<File>.video(): Video = when (this) {
    is NextVideo.Local -> LocalVideo(file)
    is NextVideo.Server -> ServerVideo(copy.account, copy.item)
}

/** The folder of the show [file] is an episode of: one at the top of the library, or a season's folder in one. */
private fun showFolder(app: DesktopApp, file: File): File? {
    val root = app.settings.libraryRoot?.let(::File) ?: return null
    val folder = file.parentFile ?: return null
    return when {
        folder.parentFile == root -> folder
        folder.parentFile?.parentFile == root && seasonNumber(folder.name) != null -> folder.parentFile
        else -> null
    }
}

private fun nextFile(file: File): Video? {
    val videos = file.parentFile?.let(::videosIn).orEmpty()
    val index = videos.indexOfFirst { it.name == file.name }
    return if (index < 0) null else videos.getOrNull(index + 1)?.let(::LocalVideo)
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
            val title = RecentVideos.title(video.name, videosIn(parent).map { it.name }, settings.tidyNames, ::episodeLabel)
            val path = video.absolutePath
            Resume(
                video = LocalVideo(video),
                show = RecentVideos.show(settings.title(parent.name).takeIf { parent != root }, title),
                title = title,
                left = settings.duration(path) - settings.position(path),
                progress = settings.progress(path),
                of = generateSequence(parent) { it.parentFile }.firstOrNull { it.parentFile == root }?.path,
            )
        }
        .toList()
}

/** The first video in [folder]'s subfolders, for a show split into seasons, looking at most [depth] levels down. */
private fun coverIn(folder: File, depth: Int = 3): File? {
    if (depth == 0) return null
    return folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }
        .sortedWith(compareBy(NaturalOrder) { it.name })
        .firstNotNullOfOrNull { dir -> videosIn(dir).firstOrNull() ?: coverIn(dir, depth - 1) }
}

/** What to go on with on the media servers ([serverStops]), with [matches] saying which folder each show is under. */
private fun serverResume(app: DesktopApp, matches: Map<File, List<ServerCopy>>): List<Resume> {
    val merged = matches.flatMap { (dir, copies) -> copies.map { (it.account.id to it.item.id) to dir.path } }.toMap()
    return serverStops(app.serverLibrary, app.settings, merged, ::episodeLabel).map { stop ->
        Resume(
            video = ServerVideo(stop.account, stop.item),
            show = stop.show,
            title = stop.title,
            left = stop.length - stop.position,
            progress = (stop.position / stop.length).toFloat().coerceIn(0f, 1f),
            of = stop.of,
            faded = !app.serverLibrary.reachable(stop.account),
        )
    }
}

/** Local and server videos to go on with ([mergeContinueWatching]). */
private fun continueWatching(app: DesktopApp, local: List<Resume>, server: List<Resume>): List<Resume> =
    mergeContinueWatching(
        local, server, app.settings.recent,
        key = { it.video.key },
        of = { it.of },
        mixed = { app.settings.serverShowsMixed((it.video as ServerVideo).account.id) },
    )

private val Card.RemoteVideo.video: ServerVideo get() = ServerVideo(copy.account, copy.item)

/** The library's folders as far as servers' shows are matched with them; none without a server. */
private fun showsToMatch(app: DesktopApp): List<LocalShow<File>> =
    if (app.servers.accounts.isEmpty()) emptyList() else localShows(app.settings.libraryRoot?.let(::File))

/** A page's cards are of files on this computer. */
private typealias LibraryCardModel = Card<File, File>

/**
 * The page of a show or a season that's in a local folder, on servers, or both, or of a server's
 * folder; null while there's nothing to show yet ([ShowPages.page]). [folder] is the local folder
 * [listing] lists, [season] its season's number if it is one, and [above] the videos of the show's
 * folder over it. Lists what it needs from the servers.
 */
@Composable
private fun pageSections(
    app: DesktopApp,
    folder: File?,
    place: ServerPlace?,
    listing: Listing,
    season: Int?,
    above: List<File>,
    matches: Map<File, List<ServerCopy>>,
): List<Section<File, File>>? {
    val page = showPages(app).page(
        place, listing.folders.map { it.dir }, listing.videos, matches,
        // only a folder at the top of the library is a show, and a season's folder is inside one
        show = folder?.let { if (season != null) it.parentFile else it }, season = season, above = above,
    )
    LoadServerChildren(app.servers, app.serverLibrary, page.load)
    return page.sections
}

/** The large picture for a server's page: the episode stopped partway, or the first not watched, or the first. */
private fun pictureOf(app: DesktopApp, title: String, cards: List<LibraryCardModel>): Picture? {
    val settings = app.settings
    fun position(card: LibraryCardModel) = when (card) {
        is Card.LocalFile -> settings.position(card.key)
        is Card.RemoteVideo -> card.copy.item.position
        else -> 0.0
    }
    val videos = cards.filter {
        it is Card.LocalFile || it is Card.RemoteVideo && app.serverLibrary.reachable(it.copy.account)
    }
    val stopped = videos.firstOrNull { position(it) > 0 }
    val card = stopped ?: videos.firstOrNull {
        if (it is Card.LocalFile) !settings.watched(it.key) else !(it as Card.RemoteVideo).copy.item.played
    } ?: videos.firstOrNull() ?: return null
    val (video, length) = when (card) {
        is Card.LocalFile -> LocalVideo(card.file) to settings.duration(card.key)
        else -> (card as Card.RemoteVideo).video to (card.copy.item.runtime ?: 0.0)
    }
    val going = stopped != null && length > 0
    return Picture(
        video, title, card.title.takeIf { it != title },
        left = if (going) length - position(card) else null,
        progress = if (going) (position(card) / length).toFloat().coerceIn(0f, 1f) else 0f,
    )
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
 * Each media server signed in to has its icon here too. [drawsFrame] is [ownsFrame].
 */
@Composable
internal fun LibraryHeader(
    app: DesktopApp,
    folder: File?,
    onOpenFolder: (File) -> Unit,
    onOpenSettings: () -> Unit,
    onRestartToUpdate: () -> Unit = {},
    onOpenServerSettings: () -> Unit = onOpenSettings,
    drawsFrame: Boolean = ownsFrame,
    place: ServerPlace? = null,
    onOpenPlace: (ServerPlace?) -> Unit = {},
) {
    val (root, current) = locate(app, folder)
    // over the large picture, everything in the bar is light
    val onPicture = app.pictureUnderHeader != null
    val color = if (onPicture) Color.White.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant
    val hover = if (onPicture) Color.White else MaterialTheme.colorScheme.onSurface
    // the way back up: what each place is called, and how to open it
    val above: List<Pair<String, () -> Unit>> = when {
        place == null -> generateSequence(current?.takeIf { it != root }?.parentFile) { it.parentFile?.takeIf { _ -> it != root } }
            .takeWhile { root != null && it.path.startsWith(root.path) }
            .toList().reversed()
            .map { dir -> (if (dir == root) tr("Library") else app.settings.title(dir.name)) to { onOpenFolder(dir) } }
        else -> {
            val local = place.localShow?.let(::File)
            listOf<Pair<String, () -> Unit>>(tr("Library") to { onOpenPlace(null) }) + if (local != null) {
                listOf(app.settings.title(local.name) to { onOpenFolder(local) })
            } else {
                generateSequence(place.above) { it.above }.toList().reversed().map { it.title to { onOpenPlace(it) } }
            }
        }
    }
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (SERVER_ICONS_AT_START) {
            // where the app draws the frame, as far from the window's edge as from its top
            val inset = if (drawsFrame) (HeaderStart - (HeaderHeight - ServerIconSize) / 2).coerceAtLeast(0.dp) else 0.dp
            // a path entry brings 8 dp of its own, the home label none
            val gap = when {
                above.isNotEmpty() -> 4.dp
                drawsFrame -> 12.dp
                else -> 0.dp
            }
            ServerIcons(app, color, hover, onOpenServerSettings, Modifier.movedLeft(inset), Modifier.padding(end = gap))
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            // at the top there's nothing to go back up to; where no traffic lights fill the
            // corner, it says where you are instead of standing empty
            if (above.isEmpty() && drawsFrame) {
                Text(
                    tr("Library"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (onPicture) Color.White else MaterialTheme.colorScheme.onSurface,
                )
            }
            above.forEachIndexed { i, (name, open) ->
                if (i > 0) Text("/", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                TextAction(
                    name,
                    onClick = open,
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                    hoverColor = hover,
                )
            }
        }
        if (app.settings.updatesInHeader) UpdatePill(app, onRestartToUpdate, Modifier.padding(end = 6.dp))
        if (!SERVER_ICONS_AT_START) {
            ServerIcons(app, color, hover, onOpenServerSettings, Modifier, Modifier.padding(end = 4.dp))
        }
        AnimatedVisibility(app.backgroundScoring.busy, enter = fadeIn(), exit = fadeOut()) {
            QuickHint(tr("Working out known words in your videos"), below = true) {
                ScoringRing(app.backgroundScoring.progress, onPicture)
            }
        }
        IconAction(onClick = onOpenSettings, color = color, hoverColor = hover) { SettingsCog(it) }
    }
}

/**
 * How far the background word count has got. Over the large picture it's white on a dark disc, so
 * it shows whatever the picture is.
 */
@Composable
internal fun ScoringRing(progress: Float, onPicture: Boolean) {
    // never quite empty, so there is something to see from the start
    val shown by animateFloatAsState(progress.coerceIn(0.04f, 1f), tween(400), label = "scoring")
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.padding(horizontal = 2.dp).size(22.dp)
            .background(if (onPicture) Color.Black.copy(alpha = 0.55f) else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            progress = { shown },
            modifier = Modifier.size(14.dp),
            color = if (onPicture) Color.White else scheme.primary,
            trackColor = if (onPicture) Color.White.copy(alpha = 0.3f) else scheme.onSurfaceVariant.copy(alpha = 0.3f),
            strokeWidth = 2.dp,
            gapSize = 0.dp,
        )
    }
}

/**
 * Everything below the header: the folder's contents or a [place] on a media server, or a way to
 * choose the library folder. [onOpenPlace] is given null to go back to the top of the library.
 */
@Composable
internal fun LibraryBody(
    app: DesktopApp,
    folder: File?,
    onOpenFolder: (File) -> Unit,
    onOpenVideo: (Video) -> Unit,
    place: ServerPlace? = null,
    onOpenPlace: (ServerPlace?) -> Unit = {},
) {
    val (root, found) = locate(app, folder)
    val current = if (place != null) place.localShow?.let(::File) else found
    val fromServers = app.serverLibrary.accounts.any { !app.serverLibrary.home(it)?.items.isNullOrEmpty() }
    // a server that signs Mizune out takes its pages with it
    val gone = place != null && place.copies.none { it.account in app.serverLibrary.accounts }
    LaunchedEffect(gone) { if (gone) onOpenPlace(null) }
    if (current == null && place == null && !fromServers && app.serverLibrary.accounts.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Your library"), style = MaterialTheme.typography.headlineMedium)
                Text(
                    tr("Choose the folder that holds your videos, or add a Plex or Jellyfin server."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            chooseFolder(null)?.let {
                                app.settings.updateLibraryRoot(it.path)
                                onOpenFolder(it)
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        elevation = null,
                    ) { Text(tr("Choose folder"), style = MaterialTheme.typography.labelLarge) }
                    SmallButton(tr("Add a server…")) { app.servers.openSignIn() }
                }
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
                FolderContents(app, current, atRoot = place == null && current == root, place, onOpenFolder, onOpenVideo, onOpenPlace)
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
    folder: File?,
    atRoot: Boolean,
    place: ServerPlace?,
    onOpenFolder: (File) -> Unit,
    onOpenVideo: (Video) -> Unit,
    onOpenPlace: (ServerPlace?) -> Unit,
) {
    var listing by remember(folder) { mutableStateOf(if (folder == null) Listing(emptyList(), emptyList()) else null) }
    // the number of the season this folder holds, and the videos beside it in its show's folder
    val root = app.settings.libraryRoot?.let(::File)
    val season = folder?.takeIf { place == null && it.parentFile?.parentFile == root }?.let { seasonNumber(it.name) }
    var besideSeason by remember(folder) { mutableStateOf(emptyList<File>()) }
    // the library's folders as matched with the servers' shows
    var toMatch by remember(folder) { mutableStateOf(emptyList<LocalShow<File>>()) }
    // listed again when a menu changes what's watched, for the folders' counts
    LaunchedEffect(folder, app.settings.progressChanges, app.servers.accounts) {
        if (folder == null) return@LaunchedEffect
        toMatch = withContext(Dispatchers.IO) { showsToMatch(app) }
        if (season != null) besideSeason = withContext(Dispatchers.IO) { videosIn(folder.parentFile) }
        listing = withContext(Dispatchers.IO) { list(folder, app.settings) }
    }
    // only at the top of the library, where you land when you open the app
    var resume by remember(folder) { mutableStateOf(emptyList<Resume>()) }
    // below the top, with large pictures, the folder's own
    var own by remember(folder) { mutableStateOf<Picture?>(null) }
    val pictures = app.settings.largePictures
    // the grid waits for the first look, so Continue watching doesn't push the folders down after they're drawn
    var looked by remember(folder) { mutableStateOf(!atRoot && (!pictures || place != null)) }
    val recent = app.settings.recent
    val wanted = atRoot && app.settings.continueWatching
    LaunchedEffect(folder, recent, wanted, pictures, app.settings.progressChanges, app.settings.displayLanguage) {
        resume = if (wanted && folder != null) withContext(Dispatchers.IO) { stopped(app, folder) } else emptyList()
        own = if (!atRoot && place == null && pictures && folder != null) withContext(Dispatchers.IO) { pictureOf(app, folder) } else null
        looked = true
    }
    val shown = listing ?: return
    if (!looked) return
    // at the top every folder's shows, below it only those of the folder being shown or the one above
    val candidates = if (place == null) showPages(app).showCandidates(toMatch) else emptyMap()
    LoadShowNumbering(app.servers, app.serverLibrary, candidates.filterKeys { atRoot || it == folder || it == folder?.parentFile }.values.flatten())
    val matches = if (candidates.isEmpty()) emptyMap() else showPages(app).showMatches(toMatch)
    if (wanted) LoadPlayedHere(app.servers, app.serverLibrary, app.settings.recent)
    // read here, so a video taken out of the row or marked goes at once
    app.settings.progressChanges
    val continuing = if (wanted) continueWatching(app, resume, serverResume(app, matches)) else emptyList()
    // the library's own folder by its name too, as every folder below it is; the header says Library
    val title = place?.title ?: folder?.let { app.settings.title(it.name) }.orEmpty().ifEmpty { tr("Your library") }
    val sections = if (atRoot) {
        showPages(app).home(shown.folders.map { it.dir }, shown.videos, matches, continuing.isNotEmpty(), toMatch)
    } else {
        pageSections(app, folder, place, shown, season, besideSeason, matches) ?: return
    }
    // under a header laid over the page, the page starts below it
    val overlay = LocalHeaderOverlay.current
    // at the top, the last video left, in place of the first of Continue watching; below, the folder's own
    val first = continuing.firstOrNull { !it.faded }.takeIf { pictures }
    val picture = when {
        atRoot -> first?.picture()
        place != null -> if (pictures) pictureOf(app, title, sections.flatMap { it.cards }) else null
        else -> own
    }
    val row = if (atRoot && picture != null) continuing - first!! else continuing
    if (sections.isEmpty() && (continuing.isEmpty() || !atRoot)) {
        Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 28.dp + overlay, bottom = 28.dp)) {
            PageTitle(title, null)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No videos here."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    // a group of its own says whose it is
    val server = place?.copies?.first()?.account?.takeIf { !app.settings.serverShowsMixed(it.id) }
    val listed = sections.flatMap { it.cards }
    // a server's own group isn't counted with the library's folder
    val counted = sections.filterNot { it.key.startsWith("server:") }.flatMap { it.cards }
    // without a folder of its own there's nothing here to count
    val detail = server?.let { tr("On {0}", it.name) } ?: if (atRoot) null else {
        libraryContents(counted.count { it.isFolder }, counted.count { !it.isFolder })
    }
    // what the header goes clear over
    val page: Any = place ?: folder ?: Unit
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Continue watching fills one row, so the grid's column count is worked out the way GridCells.Adaptive does it
        val columns = with(LocalDensity.current) {
            val spacing = 20.dp.roundToPx()
            maxOf((maxWidth.roundToPx() - 64.dp.roundToPx() + spacing) / (232.dp.roundToPx() + spacing), 1)
        }
        val grid = rememberLazyGridState()
        val onScreen by remember(grid) {
            derivedStateOf { grid.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } }
        }
        val videos = listed.filterIsInstance<Card.LocalFile<File>>().map { LocalVideo(it.file) }
        val scores = rememberFolderScores(app, LocalKnownWords.current, videos) { it.key in onScreen }
        // about half the window, but never so short it's a strip or so tall the grid's out of sight
        val pictureHeight = (maxHeight * 0.56f).coerceIn(300.dp, 620.dp)
        // the header goes clear while the picture is under it, and solid once it has scrolled away
        val clearOfHeader = with(LocalDensity.current) { (pictureHeight - HeaderHeight).roundToPx() }
        val under by remember(picture != null, clearOfHeader) {
            derivedStateOf { picture != null && grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset < clearOfHeader }
        }
        LaunchedEffect(under) {
            if (under) app.pictureUnderHeader = page else if (app.pictureUnderHeader == page) app.pictureUnderHeader = null
        }
        DisposableEffect(page) { onDispose { if (app.pictureUnderHeader == page) app.pictureUnderHeader = null } }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(232.dp),
            modifier = Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = if (picture != null) 0.dp else 28.dp + overlay, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (picture != null) {
                item(key = "picture:" + picture.video.key, span = { GridItemSpan(maxLineSpan) }) {
                    LargePicture(app, picture, pictureHeight, onOpenVideo, onGoToFolder = if (atRoot) onOpenFolder else null)
                }
            } else {
                item(key = "title", span = { GridItemSpan(maxLineSpan) }) { PageTitle(title, detail) }
            }
            if (row.isNotEmpty()) {
                item(key = "continue", span = { GridItemSpan(maxLineSpan) }) { SectionLabel(tr("Continue watching"), Modifier.padding(top = 4.dp)) }
            }
            // the same card as any video, so it sits in the grid's rhythm; it plays from where it stopped
            items(row.take(columns), key = { "resume:" + it.video.key + ((it.video as? ServerVideo)?.account?.id ?: "") }) { item ->
                LibraryCard(
                    app = app,
                    thumbnailOf = item.video,
                    scoreMark = { rememberComprehension(app, LocalKnownWords.current, item.video)?.let { ScoreMark(it, app.settings.comprehensionTarget) } },
                    leftOff = true,
                    badge = null,
                    progress = item.progress,
                    title = item.show ?: item.title,
                    subtitle = listOfNotNull(item.show?.let { item.title }, timeRemaining(item.left)).joinToString(" · "),
                    onClick = { onOpenVideo(item.video) },
                    menu = { close -> VideoMenu(app, item.video, close, onOpenVideo, onGoToFolder = onOpenFolder) },
                    faded = item.faded,
                )
            }
            // where the top of the library has no heading, its height still sets the list apart
            if (atRoot && sections.firstOrNull()?.label == null && (row.isNotEmpty() || picture != null)) {
                item(key = "gap", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
            }
            for (section in sections) {
                section.label?.let { label ->
                    item(key = "section:" + section.key, span = { GridItemSpan(maxLineSpan) }) {
                        SectionLabel(sectionTitle(label), Modifier.padding(top = 10.dp))
                    }
                }
                items(section.cards, key = { it.key }) { card ->
                    when (card) {
                        is Card.LocalFolder -> LocalFolderCard(app, card, shown.folders.first { it.dir == card.folder }, onOpenFolder)
                        is Card.LocalFile -> {
                            val video = LocalVideo(card.file)
                            LibraryCard(
                                app = app,
                                thumbnailOf = video,
                                scoreMark = {
                                    scores[video]?.let {
                                        ScoreMark(it, app.settings.comprehensionTarget)
                                    }
                                },
                                // a title that already says which episode it is needs no place number beside it
                                badge = if (app.settings.episodeNumbers && !namesEpisode(card.title)) "${card.number}" else null,
                                progress = remember(video, app.settings.progressChanges) { app.settings.progress(video.key) },
                                watched = remember(video, app.settings.progressChanges) { app.settings.watched(video.key) },
                                title = card.title,
                                subtitle = null,
                                onClick = { onOpenVideo(video) },
                                menu = { close -> VideoMenu(app, video, close, onOpenVideo) },
                            )
                        }
                        is Card.Remote -> LibraryCard(
                            app = app,
                            thumbnailOf = ServerVideo(card.copy.account, card.copy.item),
                            badge = null,
                            progress = 0f,
                            watched = card.copy.item.played,
                            title = card.title,
                            // a show on the home page says how many episodes it has, as a folder does
                            subtitle = card.copy.item.takeIf { atRoot && it.type == ItemType.Show }?.let { show ->
                                show.episodes?.let { folderDetail(it, if (app.settings.showProgress) show.watchedEpisodes ?: 0 else 0) }
                            },
                            onClick = { onOpenPlace(card.opens) },
                            folder = true,
                            faded = !app.serverLibrary.reachable(card.copy.account),
                        )
                        is Card.RemoteVideo -> LibraryCard(
                            app = app,
                            thumbnailOf = card.video,
                            // only while the card is on screen: a server isn't asked about the whole season
                            scoreMark = {
                                rememberComprehension(app, LocalKnownWords.current, card.video)
                                    ?.let { ScoreMark(it, app.settings.comprehensionTarget) }
                            },
                            badge = card.number?.takeIf { app.settings.episodeNumbers && !namesEpisode(card.title) }?.toString(),
                            progress = if (card.copy.item.played) 0f else card.copy.item.share,
                            watched = card.copy.item.played,
                            title = card.title,
                            subtitle = null,
                            onClick = { onOpenVideo(card.video) },
                            menu = { close -> VideoMenu(app, card.video, close, onOpenVideo) },
                            faded = !app.serverLibrary.reachable(card.copy.account),
                            source = card.copy.account.kind.takeIf { card.marked },
                        )
                    }
                }
            }
        }
        Scrollbar(grid)
    }
}

@Composable
private fun LocalFolderCard(app: DesktopApp, card: Card.LocalFolder<File>, item: Folder, onOpenFolder: (File) -> Unit) {
    // a folder that opens a server's episodes too counts them with its own, once they're listed
    val shared = card.copies.isNotEmpty()
    val only = card.onlyOnServer.orEmpty()
    LibraryCard(
        app = app,
        thumbnailOf = item.cover?.let(::LocalVideo),
        badge = null,
        progress = 0f,
        shares = item.shares.takeUnless { shared },
        watched = item.videos > 0 && item.watched >= item.videos && card.copies.all { it.item.played },
        title = card.title,
        subtitle = if (shared && card.onlyOnServer == null) {
            null
        } else {
            folderDetail(item.videos + only.size, if (app.settings.showProgress) item.watched + only.count { it.item.played } else 0)
        },
        onClick = { onOpenFolder(item.dir) },
        menu = { close ->
            Choice(tr("Mark all as watched"), close, { TickIcon(it) }) { videosUnder(item.dir).forEach { app.settings.markWatched(it.absolutePath) } }
            Choice(tr("Clear progress"), close, { ResetIcon(it) }) { videosUnder(item.dir).forEach { app.settings.clearProgress(it.absolutePath) } }
            FileMenu(item.dir, close)
        },
        folder = true,
    )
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
    onOpenVideo: (Video) -> Unit,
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
        val score = rememberComprehension(app, LocalKnownWords.current, item.video)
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
                if (item.left != null || score != null) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (item.left != null && app.settings.showProgress && app.settings.videoProgress) {
                        Box(Modifier.width(200.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.3f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(item.progress.coerceIn(0f, 1f)).background(Color.White))
                        }
                    }
                    item.left?.let { Text(timeRemaining(it), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.88f)) }
                    score?.let { ScoreMark(it, app.settings.comprehensionTarget) }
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
                Text(if (item.left != null) tr("Resume") else tr("Play"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = Color(0xFF1B1A18))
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
private fun rememberLargeFrame(app: DesktopApp, video: Video): ImageBitmap? {
    val version = app.thumbnails.versions[video.key]
    val position = app.settings.position(video.key)
    // one never started has its own frame, a fifth of the way in, as its card does
    LaunchedEffect(video, position) { app.thumbnails.requestLarge(video, position) }
    return remember(video, version) { app.thumbnails.large(video) }
}

@Composable
internal fun LibraryCard(
    app: DesktopApp,
    thumbnailOf: Video?,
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
    // on a media server that can't be reached: dimmed, and it doesn't open
    faded: Boolean = false,
    // the mark of the server an episode is on, where it's listed among local files
    source: ServerKind? = null,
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
        (if (faded) Modifier.alpha(0.45f) else Modifier.hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand))
            .then(if (menu == null || faded) Modifier else Modifier.pointerInput(Unit) {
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
            if (source != null || scoreMark != null) {
                // as far from the foot as from the side, moving up to stay clear of the progress line
                val line = shares == null && progress > 0f && settings.showProgress && settings.videoProgress
                val key = thumbnailOf?.key
                // where they were last drawn, so a change made while watching is still seen to move
                val lift = remember(key) { Animatable(if (app.lineUnderMarks[key] ?: line) 1f else 0f) }
                LaunchedEffect(key, line) {
                    if (key != null) app.lineUnderMarks[key] = line
                    lift.animateTo(if (line) 1f else 0f, tween(280))
                }
                val inset = 8.dp
                Row(
                    // the progress track is 4.dp high and starts 7.dp above the edge
                    Modifier.align(Alignment.BottomEnd).padding(end = inset, bottom = inset + 11.dp * lift.value),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (source != null) {
                        Box(
                            Modifier.background(scheme.background.copy(alpha = 0.82f), RoundedCornerShape(6.dp)).padding(3.dp),
                        ) { ServiceMark(source, scheme.onSurface) }
                    }
                    scoreMark?.invoke()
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
    video: Video,
    close: () -> Unit,
    onOpenVideo: (Video) -> Unit,
    onGoToFolder: ((File) -> Unit)? = null,
) = when (video) {
    is LocalVideo -> {
        val file = video.file
        val path = video.key
        val partway = app.settings.position(path) > 0
        if (partway) Choice(tr("Play from the start"), close, { StartIcon(it) }) { app.settings.clearProgress(path); onOpenVideo(video) }
        if (!app.settings.watched(path)) Choice(tr("Mark as watched"), close, { TickIcon(it) }) { app.settings.markWatched(path) }
        if (partway || app.settings.watched(path)) Choice(tr("Clear progress"), close, { ResetIcon(it) }) { app.settings.clearProgress(path) }
        if (onGoToFolder != null) {
            Choice(tr("Go to folder"), close, { GoToFolderIcon(it) }) { onGoToFolder(file.parentFile) }
            Choice(tr("Remove from row"), close, { RemoveIcon(it) }) { app.settings.forgetRecent(path) }
        }
        FileMenu(file, close)
    }
    // how far it has been watched is kept here and on the server, so both are told
    is ServerVideo -> {
        val copy = ServerCopy(video.account, video.item)
        val key = video.key
        val played = video.item.played
        if (!played) Choice(tr("Mark as watched"), close, { TickIcon(it) }) {
            app.settings.markWatched(key)
            app.serverLibrary.setPlayed(copy, true)
        }
        if (played || video.item.position > 0 || app.settings.position(key) > 0 || app.settings.watched(key)) {
            Choice(tr("Clear progress"), close, { ResetIcon(it) }) {
                app.settings.clearProgress(key)
                app.serverLibrary.setPlayed(copy, false)
            }
        }
        if (onGoToFolder != null) Choice(tr("Remove from row"), close, { RemoveIcon(it) }) { app.settings.hideFromRow(key) }
        Unit
    }
}

/** What a right click on any file or folder offers: finding it outside the app. */
@Composable
private fun FileMenu(file: File, close: () -> Unit) {
    val toast = LocalToast.current
    Choice(revealLabel, close, { RevealIcon(it) }) { reveal(file) }
    Choice(tr("Copy path"), close, { CopyIcon(it) }) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(file.absolutePath), null)
        toast(tr("Path copied"))
    }
}

/** A menu row, with its [icon] in front, that closes the menu as it does what it says. */
@Composable
private fun Choice(title: String, close: () -> Unit, icon: @Composable (Color) -> Unit, action: () -> Unit) =
    MenuChoice(title, selected = false, icon = icon) { close(); action() }

private val revealLabel = when {
    isMac -> tr("Show in Finder")
    isWindows -> tr("Show in Explorer")
    else -> tr("Open containing folder")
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

/**
 * A frame from [video]: its own, a fifth of the way in and kept, so it never shows how far you
 * got; or with [leftOff], where it was left now, for Continue watching.
 */
@Composable
private fun rememberThumbnail(app: DesktopApp, video: Video, leftOff: Boolean = false): ImageBitmap? {
    val version = app.thumbnails.versions[video.key]
    val position = app.settings.position(video.key)
    LaunchedEffect(video, if (leftOff) position else null) {
        if (leftOff && position > 0) {
            app.thumbnails.requestLeftOff(video, position)
        } else if (app.thumbnails.cached(video) == null) {
            app.thumbnails.request(video, "20%")
        }
    }
    return remember(video, version) { app.thumbnails.cached(video, leftOff && position > 0) }
}

internal val ComprehensionScore.label: String get() = tr("{0}% known", percent)

@Composable
internal fun ScoreMark(score: ComprehensionScore, target: Int) {
    val percent = score.percent
    if (percent == null) ScoreBadge(null, target)
    else QuickHint(scoreExplanation(percent)) { ScoreBadge(percent, target) }
}
