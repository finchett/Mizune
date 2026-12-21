package app.mizune.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import app.mizune.player.MpvOwner
import app.mizune.player.ThumbnailGenerator
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import app.mizune.App
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.OutlinedButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import app.mizune.PlayerVideo
import app.mizune.servers.Card
import app.mizune.servers.ItemType
import app.mizune.servers.LocalShow
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKeys
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerPlace
import app.mizune.servers.ServerStatus
import app.mizune.servers.localShows
import app.mizune.servers.mergeContinueWatching
import app.mizune.servers.seasonNumber
import app.mizune.servers.serverStops
import app.mizune.showPages
import app.mizune.title
import app.mizune.PhoneLibrary
import app.mizune.Prefs
import app.mizune.dictionary.BundledDictionaries
import app.mizune.library.LibraryFile
import app.mizune.library.NaturalOrder
import app.mizune.library.Progress
import app.mizune.library.RecentVideos
import androidx.compose.foundation.lazy.grid.GridItemSpan
import app.mizune.library.formatTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Listing(
    val folders: List<LibraryFile>,
    val videos: List<LibraryFile>,
    val all: List<LibraryFile>,
    val episodeCounts: Map<String, Int>,
    /** How many of each folder's videos are watched, and how far through each one, in order (see [Progress]). */
    val watchedCounts: Map<String, Int>,
    val shares: Map<String, List<List<Float>>>,
    /** The first video inside each folder, whose frame stands for it in the grid. */
    val covers: Map<String, LibraryFile>,
)

private data class Entry(val file: LibraryFile, val episodes: Int, val cover: LibraryFile?, val watched: Int, val shares: List<List<Float>>)

/**
 * A video stopped partway, to pick up again: its show (null for one at the top), name, and how far
 * in. [of] is the folder of its show, or that its server's show is merged with, so that it's only
 * picked up once; [faded] while its media server can't be reached.
 */
private data class Resume(
    val video: PlayerVideo,
    val show: String?,
    val title: String,
    val left: String,
    val progress: Float,
    val of: String? = null,
    val faded: Boolean = false,
)

/** Where the library is: the folders down from its top, and the page on a media server if it's on one. */
private data class Where(val path: List<LibraryFile>, val place: ServerPlace?) {
    /** How far down it is, for the way the pages slide. */
    val depth: Int get() = path.size + generateSequence(place) { it.above }.count()
}

@Composable
fun LibraryScreen(
    app: App,
    onOpenVideo: (PlayerVideo) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val context = LocalContext.current
    var treeUri by remember { mutableStateOf(app.prefs.libraryTreeUri) }
    val root = remember(treeUri) {
        treeUri?.let(Uri::parse)
            ?.takeIf { runCatching { DocumentFile.fromTreeUri(context, it)?.canRead() == true }.getOrDefault(false) }
            ?.let(LibraryFile::root)
    }
    var path by remember(root) { mutableStateOf(listOfNotNull(root)) }
    // the page of a media server that's open, if one is; the folders in [path] are under it
    // kept in the app, so that back from a video comes out on the page it was opened from
    var place by remember(root) { mutableStateOf(app.libraryPlace) }
    LaunchedEffect(place) { app.libraryPlace = place }
    // reopen the folder you were last in (and don't save until that's done)
    var restoring by remember(root) { mutableStateOf(true) }
    LaunchedEffect(root) {
        val names = app.prefs.libraryPath?.split('/')?.filter { it.isNotEmpty() }.orEmpty()
        if (root == null || names.isEmpty()) {
            restoring = false
            return@LaunchedEffect
        }
        val start: LibraryFile = root
        val restored = withContext(Dispatchers.IO) {
            var current = start
            val stack = mutableListOf(start)
            for (name in names) {
                current = LibraryFile.list(context, current).firstOrNull { it.name == name }?.takeIf { it.isDirectory } ?: break
                stack.add(current)
            }
            stack
        }
        path = restored
        restoring = false
    }
    LaunchedEffect(path, restoring) {
        if (!restoring && path.isNotEmpty()) {
            app.prefs.libraryPath = path.drop(1).joinToString("/") { it.name }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.prefs.libraryTreeUri = uri.toString()
            treeUri = uri.toString()
        }
    }

    // up one page: from a server's page to the one above it, or to the folder it's a show of
    fun up() {
        val open = place
        if (open == null) path = path.dropLast(1) else place = if (open.localShow != null) null else open.above
    }
    BackHandler(enabled = path.size > 1 || place != null) { up() }

    val controlsVisible = remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { ThumbnailGenerator.requestAbort() }
    }
    LoadServerHomes(app.servers, app.serverLibrary)
    val known = rememberComprehensionDeck(app)
    ScoreInBackground(app, known, root)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            if (root == null && app.serverLibrary.accounts.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Your library", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Choose the folder that holds your shows, e.g. Movies/Immersion, or add a Plex or Jellyfin server.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { pickFolder.launch(null) }) { Text("Choose folder") }
                            OutlinedButton(onClick = { app.servers.openSignIn() }) { Text("Add a server…") }
                        }
                    }
                }
            } else if (!restoring) {
                // each folder is its own grid, so one can slide out while the next slides in.
                // Held back until the folder you were last in is known, so opening the app doesn't
                // animate from the root to it.
                AnimatedContent(
                    targetState = Where(path, place),
                    contentKey = { it.path.lastOrNull()?.uri?.toString() to it.place },
                    transitionSpec = { Motion.intoFolder(deeper = targetState.depth >= initialState.depth) },
                    label = "folder",
                ) { at ->
                    FolderGrid(
                        app = app,
                        root = root,
                        path = at.path,
                        place = at.place,
                        title = at.place?.title ?: if (at.path.size > 1) app.title(at.path.last().name) else "Your library",
                        controlsVisible = controlsVisible,
                        onOpenFolder = { child -> path = path + child },
                        onOpenPlace = { place = it },
                        onGoToFolders = { path = it },
                        onOpenVideo = onOpenVideo,
                        known = known,
                    )
                }
            }

            AnimatedVisibility(
                visible = controlsVisible.value,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                // safeDrawing takes in the camera cutout, so nothing here sits under a hole punch,
                // on whichever edge it ends up in landscape
                Row(
                    Modifier.fillMaxWidth().safeDrawingPadding().padding(start = 14.dp, end = 10.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ServerIcons(app, onOpenServerSettings)
                    // the folder's own name is the page title; the chip is the way back up, and
                    // gives up its width first when an update needs room
                    Box(Modifier.weight(1f)) {
                        val open = place
                        if (open != null || path.size > 1) {
                            FolderChip(
                                name = when {
                                    open == null -> if (path.size > 2) app.title(path[path.size - 2].name) else "Library"
                                    open.localShow != null -> app.title(path.last().name)
                                    else -> open.above?.title ?: "Library"
                                },
                                onUp = ::up,
                            )
                        }
                    }
                    // the rest of the library's words being counted, in the background
                    AnimatedVisibility(app.backgroundScoring.busy, enter = fadeIn(), exit = fadeOut()) {
                        ScoringRing(app.backgroundScoring.progress)
                    }
                    if (app.prefs.updatesInHeader) UpdatePill(app)
                    SettingsButton(onOpenSettings)
                }
            }

            val setupStatus by BundledDictionaries.status.collectAsState()
            JustUpdated(app)
            setupStatus?.let {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 12.dp),
                ) {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** The last listing of each folder, kept while the app runs so navigation doesn't wait on SAF. */
private object LibraryCache {
    private const val KEEP = 16
    private val folders = object : LinkedHashMap<String, Listing>(0, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Listing>) = size > KEEP
    }

    operator fun get(uri: String): Listing? = synchronized(folders) { folders[uri] }

    operator fun set(uri: String, listing: Listing) {
        synchronized(folders) { folders[uri] = listing }
    }

    /** What Continue watching showed last at the top of each library, null for nothing to show. */
    private val resumes = HashMap<String, Resume?>()

    fun lookedForResume(root: String): Boolean = synchronized(resumes) { root in resumes }

    fun resume(root: String): Resume? = synchronized(resumes) { resumes[root] }

    fun setResume(root: String, resume: Resume?) {
        synchronized(resumes) { resumes[root] = resume }
    }
}

private val NoListing = Listing(emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap())

/**
 * One page's contents: its own listing, thumbnails and scroll position. [path] leads from the
 * library's [root] to the folder it's in, and [place] is the page of a media server it's of, if
 * it's of one; the folder is then only the one that holds the show, which a season or an episode
 * of the server's is merged with. Both are empty for a library that's only on servers.
 */
@Composable
private fun FolderGrid(
    app: App,
    root: LibraryFile?,
    path: List<LibraryFile>,
    place: ServerPlace?,
    title: String,
    controlsVisible: MutableState<Boolean>,
    onOpenFolder: (LibraryFile) -> Unit,
    onOpenPlace: (ServerPlace?) -> Unit,
    onGoToFolders: (List<LibraryFile>) -> Unit,
    onOpenVideo: (PlayerVideo) -> Unit,
    known: Set<String>?,
) {
    val context = LocalContext.current
    val atRoot = place == null && path.size <= 1
    // the folder that's listed: the one shown, or for a server's season the one of the show it's merged with
    val folder = if (place == null) path.lastOrNull() else path.lastOrNull()?.takeIf { place.localShow == it.uri.toString() }
    // a server that signs Mizune out takes its pages with it
    val gone = place != null && place.copies.none { it.account in app.serverLibrary.accounts }
    LaunchedEffect(gone) { if (gone) onOpenPlace(null) }
    val library = remember(folder, place) { PhoneLibrary(context) }
    val pages = remember(library) { app.showPages(library) }
    // what this folder held last time, so coming back from a video paints at once; the listing is
    // then refreshed in the background in case the folder has changed
    var listing by remember(folder) { mutableStateOf(if (folder == null) NoListing else LibraryCache[folder.uri.toString()]) }
    // counts changes made from a card's menu, to list again and look again for what Continue watching shows
    var changes by remember(folder) { mutableIntStateOf(0) }
    // the library's folders as matched with the servers' shows, and the videos beside a season in its show's folder
    var toMatch by remember(folder, place) { mutableStateOf(emptyList<LocalShow<LibraryFile>>()) }
    val season = folder?.takeIf { place == null && path.size == 3 }?.let { seasonNumber(it.name) }
    var besideSeason by remember(folder) { mutableStateOf(emptyList<LibraryFile>()) }
    LaunchedEffect(folder, changes) {
        if (folder == null) return@LaunchedEffect
        val fresh = withContext(Dispatchers.IO) { list(context, app.prefs, folder) }
        LibraryCache[folder.uri.toString()] = fresh
        listing = fresh
    }
    LaunchedEffect(folder, place, app.servers.accounts) {
        toMatch = withContext(Dispatchers.IO) {
            if (app.servers.accounts.isEmpty() || root == null) emptyList() else localShows(library, library.folders(root))
        }
        if (season != null) besideSeason = withContext(Dispatchers.IO) { library.videos(path[path.size - 2]) }
    }
    // only at the top of the library. What it showed last paints at once, as the listing does; the
    // first time, the grid waits for it, so Continue watching doesn't push the folders down
    val key = folder?.uri?.toString().orEmpty()
    val wanted = atRoot && app.prefs.continueWatching
    var resume by remember(folder) { mutableStateOf(if (wanted) LibraryCache.resume(key) else null) }
    var looked by remember(folder) { mutableStateOf(!wanted || LibraryCache.lookedForResume(key)) }
    val scope = rememberCoroutineScope()
    fun changeAllUnder(dir: LibraryFile, change: (String) -> Unit) = scope.launch {
        withContext(Dispatchers.IO) { videosUnder(context, dir).forEach { change(it.uri.toString()) } }
        resume = null
        changes++
    }
    LaunchedEffect(folder, changes) {
        if (!wanted) return@LaunchedEffect
        val found = folder?.let { withContext(Dispatchers.IO) { lastStopped(context, app, it) } }
        LibraryCache.setResume(key, found)
        resume = found
        looked = true
    }

    // warm the cache so scrolling never waits on a decode
    LaunchedEffect(listing, resume) {
        val videos = listing?.let { it.videos + it.covers.values } ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            (resume?.video as? PlayerVideo.Local)?.let { app.thumbnails.load(leftOffKey(it.file)) }
            videos.forEach { app.thumbnails.load(it.uri.toString()) }
        }
    }

    // fill in missing thumbnails while the library is open (libmpv is free then), folder covers too.
    // Continue watching's frame from where it was left comes first, and is taken again once it's been
    // watched further on; every other card keeps the video's own frame, a fifth of the way in
    LaunchedEffect(listing, resume) {
        val videos = listing?.let { it.videos + it.covers.values } ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            (resume?.video as? PlayerVideo.Local)?.file?.let { video ->
                val key = leftOffKey(video)
                val watched = app.prefs.position(video.uri.toString())
                val needed = !app.thumbnails.exists(key) || kotlin.math.abs(app.prefs.thumbnailPosition(key) - watched) > 30.0
                if (needed && !generate(context, app, video.uri.toString(), key, watched)) return@withContext
            }
            for (video in videos) {
                // left for another folder: its thumbnails come first
                if (!isActive) return@withContext
                val uri = video.uri.toString()
                // before Continue watching had its own frame, a watched video's was taken where it was left
                val needed = !app.thumbnails.exists(uri) || app.prefs.thumbnailPosition(uri) > 0
                if (needed && !generate(context, app, uri, uri, 0.0)) return@withContext
            }
        }
    }

    val gridState = rememberLazyGridState()
    // controls hide as you scroll into the grid and come back when you scroll up
    var lastIndex by remember { mutableIntStateOf(0) }
    var lastOffset by remember { mutableIntStateOf(0) }
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val scrollingDown = index > lastIndex || (index == lastIndex && offset > lastOffset + 8)
                val scrollingUp = index < lastIndex || (index == lastIndex && offset < lastOffset - 8)
                if (scrollingDown && index > 0) controlsVisible.value = false
                if (scrollingUp) controlsVisible.value = true
                lastIndex = index
                lastOffset = offset
            }
    }

    val shown = listing
    if (shown == null || !looked) {
        // the folder is listed on the IO thread; leave the space empty rather than flash a spinner
        Box(Modifier.fillMaxSize())
        return
    }
    // at the top every folder's shows, below it only those of the folder being shown or the one above
    val candidates = if (place == null) pages.showCandidates(toMatch) else emptyMap()
    val near = setOfNotNull(folder, path.getOrNull(path.size - 2))
    LoadShowNumbering(app.servers, app.serverLibrary, candidates.filterKeys { atRoot || it in near }.values.flatten())
    val matches = if (candidates.isEmpty()) emptyMap() else pages.showMatches(toMatch)
    if (wanted) LoadPlayedHere(app.servers, app.serverLibrary, app.prefs.recent)
    // what Continue watching shows: the video left last here or on a server, a show once
    val continuing = if (wanted) continueWatching(app, listOfNotNull(resume), serverResume(app, matches)) else emptyList()
    val first = continuing.firstOrNull()
    val sections = if (atRoot) {
        pages.home(shown.folders, shown.videos, matches, first != null, toMatch)
    } else {
        val page = pages.page(
            place, shown.folders, shown.videos, matches,
            // only a folder at the top of the library is a show, and a season's folder is inside one
            show = folder?.let { if (season != null) path[path.size - 2] else it }, season = season, above = besideSeason,
        )
        LoadServerChildren(app.servers, app.serverLibrary, page.load)
        page.sections ?: return
    }
    val listed = sections.flatMap { it.cards }
    // a group of its own says whose it is
    val server = place?.copies?.first()?.account?.takeIf { !app.prefs.serverShowsMixed(it.id) }
    // a server's own group isn't counted with the library's folder
    val counted = sections.filterNot { it.key.startsWith("server:") }.flatMap { it.cards }
    val detail = server?.let { "On ${it.name}" } ?: if (atRoot) null else {
        listOfNotNull(count(counted.count { it.isFolder }, "folder"), count(counted.count { !it.isFolder }, "video")).joinToString(" · ")
    }
    fun entryOf(dir: LibraryFile): Entry {
        val uri = dir.uri.toString()
        return Entry(dir, shown.episodeCounts[uri] ?: 0, shown.covers[uri], shown.watchedCounts[uri] ?: 0, shown.shares[uri].orEmpty())
    }
    fun open(file: LibraryFile) =
        onOpenVideo(if (file in shown.videos) PlayerVideo.Local(file, shown.all, path) else library.video(file))
    val onScreen by remember(gridState) {
        derivedStateOf { gridState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } }
    }
    val scores = rememberFolderScores(app, known, shown.videos, shown.all) { it in onScreen }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(200.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 60.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(start = 2.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                (detail?.ifEmpty { "Nothing here." } ?: "Nothing here.".takeIf { listed.isEmpty() && first == null })?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        first?.let { item ->
            item(key = "continue", span = { GridItemSpan(maxLineSpan) }) { GroupLabel("Continue watching") }
            // the same card as any video, so it sits in the grid's rhythm; it plays from where it stopped
            item(key = "resume") {
                val video = item.video
                val play = {
                    // back from the player comes out in the video's folder, as it would from there
                    if (video is PlayerVideo.Local) app.prefs.libraryPath = video.folders.drop(1).joinToString("/") { it.name }
                    onOpenVideo(video)
                }
                val playServer = { fromStart: Boolean -> (video as? PlayerVideo.Server)?.let { onOpenVideo(it.copy(fromStart = fromStart)) } ?: Unit }
                val detailLine = item.show?.let { "${item.title} · ${item.left}" } ?: item.left
                when (video) {
                    is PlayerVideo.Local -> VideoCard(
                        app, rememberThumbnail(app, leftOffKey(video.file)), item.show ?: item.title, number = null,
                        played = app.played(video.file.uri.toString()), detail = detailLine,
                        menu = { close ->
                            VideoMenu(
                                app, video.file, close, onPlay = play,
                                onChanged = { resume = null; changes++ },
                                onGoToFolder = { onGoToFolders(video.folders) },
                            )
                        },
                        onClick = play,
                    )
                    is PlayerVideo.Server -> VideoCard(
                        app, rememberArtwork(app, video.copy), item.show ?: item.title, number = null,
                        played = video.copy.item.playedState(), detail = detailLine, fadeIn = true, faded = item.faded,
                        menu = { close -> ServerVideoMenu(app, video.copy, close, onPlay = playServer, onChanged = { changes++ }, inRow = true) },
                        onClick = play,
                    )
                }
            }
        }
        for (section in sections) {
            section.label?.let { label ->
                item(key = "section:" + section.key, span = { GridItemSpan(maxLineSpan) }) { GroupLabel(label) }
            }
            items(section.cards, key = { it.key }) { card ->
                when (card) {
                    is Card.LocalFolder -> LocalFolderCard(
                        app, card, entryOf(card.folder),
                        onMarkWatched = { changeAllUnder(card.folder, app.prefs::markWatched) },
                        onClearProgress = { changeAllUnder(card.folder, app.prefs::clearProgress) },
                    ) { onOpenFolder(card.folder) }
                    is Card.LocalFile -> {
                        // a title that already says which episode it is needs no place number beside it
                        val number = card.number.takeIf { app.prefs.episodeNumbers && !namesEpisode(card.title) }
                        // drawn again when a menu clears a video's progress, which the card reads as it's drawn
                        key(changes) {
                            VideoCard(
                                app, rememberThumbnail(app, card.key), card.title, number,
                                played = app.played(card.key),
                                score = scores[card.key],
                                menu = { close -> VideoMenu(app, card.file, close, onPlay = { open(card.file) }, onChanged = { changes++ }) },
                            ) { open(card.file) }
                        }
                    }
                    is Card.Remote -> {
                        val item = card.copy.item
                        ShowCard(
                            app, rememberArtwork(app, card.copy), card.title,
                            // a show on the home page says how many episodes it has, as a folder does
                            detail = item.takeIf { atRoot && it.type == ItemType.Show }?.episodes
                                ?.let { Progress.folderDetail(it, if (app.prefs.showProgress) item.watchedEpisodes ?: 0 else 0) },
                            done = item.played,
                            shares = emptyList(),
                            fadeIn = true,
                            faded = !app.serverLibrary.reachable(card.copy.account),
                            menu = null,
                        ) { onOpenPlace(card.opens) }
                    }
                    is Card.RemoteVideo -> {
                        val item = card.copy.item
                        val number = card.number?.takeIf { app.prefs.episodeNumbers && !namesEpisode(card.title) }
                        key(changes) {
                            // only while the card is on screen: a server isn't asked about the whole season
                            val id = ServerKeys.of(card.copy.account, item.id)
                            val score = rememberEpisodeScore(
                                app, known, LibraryFile(Uri.parse(id), item.name, false), emptyList(),
                                visible = { card.key in onScreen }, server = card.copy,
                            )
                            VideoCard(
                                app, rememberArtwork(app, card.copy), card.title, number,
                                played = item.playedState(),
                                score = score,
                                // a film has no line of times under it
                                times = item.type != ItemType.Film,
                                fadeIn = true,
                                faded = !app.serverLibrary.reachable(card.copy.account),
                                source = card.copy.account.kind.takeIf { card.marked },
                                menu = { close ->
                                    ServerVideoMenu(app, card.copy, close, onPlay = { start -> onOpenVideo(PlayerVideo.Server(card.copy, start)) }, onChanged = { changes++ })
                                },
                            ) { onOpenVideo(PlayerVideo.Server(card.copy)) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * What a long press on a video offers, under its file's own name, which a tidy title hides. [onGoToFolder] for
 * one under Continue watching, which can be taken out of it and found in its folder.
 */
@Composable
private fun VideoMenu(
    app: App,
    video: LibraryFile,
    close: () -> Unit,
    onPlay: () -> Unit,
    onChanged: () -> Unit,
    onGoToFolder: (() -> Unit)? = null,
) {
    val uri = video.uri.toString()
    MenuName(video.name)
    val partway = app.prefs.position(uri) > 0
    val watched = app.prefs.watched(uri)
    if (partway) Choice("Play from the start", close) { app.prefs.clearProgress(uri); onChanged(); onPlay() } else Choice("Play", close, onPlay)
    if (!watched) Choice("Mark as watched", close) { app.prefs.markWatched(uri); onChanged() }
    if (partway || watched) Choice("Clear progress", close) { app.prefs.clearProgress(uri); onChanged() }
    if (onGoToFolder != null) {
        Choice("Go to folder", close, onGoToFolder)
        Choice("Remove from row", close) { app.prefs.forgetRecent(uri); onChanged() }
    }
}

/** What a long press on a media server's video offers: how far it has been watched is kept here and on the server, so both are told. */
@Composable
private fun ServerVideoMenu(
    app: App,
    copy: ServerCopy,
    close: () -> Unit,
    onPlay: (fromStart: Boolean) -> Unit,
    onChanged: () -> Unit,
    inRow: Boolean = false,
) {
    val key = ServerKeys.of(copy.account, copy.item.id)
    MenuName(copy.item.name)
    // where it was left is kept here and on the server, so both are cleared; it then starts from 0 whatever the server answers
    if (copy.item.position > 0 || app.prefs.position(key) > 0) {
        Choice("Play from the start", close) {
            app.prefs.clearProgress(key)
            app.serverLibrary.setPlayed(copy, false)
            onChanged()
            onPlay(true)
        }
    } else {
        Choice("Play", close) { onPlay(false) }
    }
    if (!copy.item.played) Choice("Mark as watched", close) {
        app.prefs.markWatched(key)
        app.serverLibrary.setPlayed(copy, true)
        onChanged()
    }
    if (copy.item.played || copy.item.position > 0 || app.prefs.position(key) > 0 || app.prefs.watched(key)) {
        Choice("Clear progress", close) {
            app.prefs.clearProgress(key)
            app.serverLibrary.setPlayed(copy, false)
            onChanged()
        }
    }
    if (inRow) Choice("Remove from row", close) { app.prefs.hideFromRow(key); onChanged() }
}

/** A file's own name at the head of its menu, quiet, since a tidy title may hide it. */
@Composable
private fun MenuName(name: String) = Text(
    name,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
)

/** A card's long-press menu, opening [at] where the finger was, in the card's frame. */
@Composable
private fun BoxScope.CardMenu(open: Boolean, at: Offset, onDismiss: () -> Unit, menu: @Composable (close: () -> Unit) -> Unit) {
    // a point to hang the menu from, since a menu opens below its anchor
    Box(Modifier.align(Alignment.TopStart).offset { at.round() }.size(0.dp)) {
        MenuCard(expanded = open, onDismiss = onDismiss, width = 280.dp) {
            CompositionLocalProvider(LocalMenuRowHeight provides 44.dp) { menu(onDismiss) }
        }
    }
}

/** Notes where a finger goes down, without taking the touch, so a long press's menu can open there. */
private fun Modifier.trackPress(onPress: (Offset) -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) onPress(event.changes.first().position)
        }
    }
}

/** A menu row that closes the menu as it does what it says. */
@Composable
private fun Choice(title: String, close: () -> Unit, action: () -> Unit) =
    MenuChoice(title, selected = false) { close(); action() }

/** Current folder, floating over the grid; tapping it goes up. */
@Composable
private fun FolderChip(name: String, onUp: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.clickable(onClick = onUp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹  ", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 320.dp),
            )
        }
    }
}

/** How far the background word count has got. */
@Composable
private fun ScoringRing(progress: Float) {
    // never quite empty, so there is something to see from the start
    val shown by animateFloatAsState(progress.coerceIn(0.04f, 1f), tween(400), label = "scoring")
    Box(
        Modifier.size(24.dp).semantics { contentDescription = "Working out known words in your videos" },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            progress = { shown },
            modifier = Modifier.size(16.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
            strokeWidth = 2.dp,
        )
    }
}

@Composable
private fun SettingsButton(onOpenSettings: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
        shape = CircleShape,
        modifier = Modifier.clickable(onClick = onOpenSettings),
    ) {
        Box(Modifier.padding(10.dp)) { SettingsCog(MaterialTheme.colorScheme.onSurface, diameter = 20.dp) }
    }
}

/** An icon for each media server signed in to, each opening its menu; nothing without any. */
@Composable
private fun ServerIcons(app: App, onOpenSettings: () -> Unit) {
    for (account in app.servers.accounts) key(account.id) { ServerIcon(app, account, onOpenSettings) }
}

@Composable
private fun ServerIcon(app: App, account: ServerAccount, onOpenSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val status = app.servers.status(account)
    val broken = status == ServerStatus.Unreachable || status == ServerStatus.SignedOut
    val scheme = MaterialTheme.colorScheme
    Box {
        Surface(
            color = scheme.surfaceVariant.copy(alpha = 0.92f),
            shape = CircleShape,
            modifier = Modifier.semantics { contentDescription = "${account.name}, ${account.kind.name} server" }
                .clickable { open = true },
        ) {
            // the size of the settings button beside it: its cog's 20 dp and 10 dp round it
            Box(Modifier.padding(13.dp)) {
                ServiceMark(account.kind, scheme.onSurface.copy(alpha = if (broken) 0.55f else 0.9f), connected = !broken)
                if (broken) Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(8.dp).background(Amber, CircleShape))
            }
        }
        MenuCard(expanded = open, onDismiss = { open = false }, width = 280.dp) {
            CompositionLocalProvider(LocalMenuRowHeight provides 44.dp) {
                ServerMenu(app.servers, app.prefs, account, onClose = { open = false }, onOpenSettings = onOpenSettings)
            }
        }
    }
}

/**
 * A folder of the library. One that a media server's show is merged with counts the server's
 * episodes that no file here is, once they're listed, with its own.
 */
@Composable
private fun LocalFolderCard(
    app: App,
    card: Card.LocalFolder<LibraryFile>,
    folder: Entry,
    onMarkWatched: () -> Unit,
    onClearProgress: () -> Unit,
    onClick: () -> Unit,
) {
    val shared = card.copies.isNotEmpty()
    val only = card.onlyOnServer.orEmpty()
    ShowCard(
        app, folder.cover?.let { rememberThumbnail(app, it.uri.toString()) }, card.title,
        detail = if (shared && card.onlyOnServer == null) {
            null
        } else {
            Progress.folderDetail(folder.episodes + only.size, if (app.prefs.showProgress) folder.watched + only.count { it.item.played } else 0)
        },
        done = folder.episodes > 0 && folder.watched >= folder.episodes && card.copies.all { it.item.played },
        shares = folder.shares.takeUnless { shared },
        menu = { close ->
            MenuName(folder.file.name)
            Choice("Open", close, onClick)
            Choice("Mark all as watched", close, onMarkWatched)
            Choice("Clear progress", close, onClearProgress)
        },
        onClick = onClick,
    )
}

/**
 * A show or other folder: a picture (or a folder mark without one), its name, and [detail] under it.
 * [done] says every video in it is watched, and [shares] how far through each one is, a group a season.
 * [faded] for one on a media server that can't be reached: dimmed, and it doesn't open.
 */
@Composable
private fun ShowCard(
    app: App,
    thumbnail: Bitmap?,
    title: String,
    detail: String?,
    done: Boolean,
    shares: List<List<Float>>?,
    menu: (@Composable (close: () -> Unit) -> Unit)?,
    fadeIn: Boolean = false,
    faded: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var pressedAt by remember { mutableStateOf(Offset.Zero) }
    val appears = fadeIn && remember { thumbnail == null }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (faded) Modifier.alpha(0.45f) else Modifier.trackPress { pressedAt = it }
                .combinedClickable(onLongClick = menu?.let { { menuOpen = true } }, onClick = onClick)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(scheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null) {
                Frame(thumbnail, appears)
            } else {
                FolderMark(scheme.onSurfaceVariant.copy(alpha = 0.55f))
            }
            // its videos a slice each, filled as far as each has been watched; once they all are, a tick alone
            // each kind of mark can be turned off in settings, or all of them
            if (done && app.prefs.showProgress && app.prefs.progressChecks) WatchedMark(Modifier.align(Alignment.TopEnd).padding(8.dp))
            else if (!done && app.prefs.showProgress && app.prefs.folderProgress && shares.orEmpty().any { group -> group.any { it > 0f } }) ProgressSlices(shares.orEmpty(), Modifier.align(Alignment.BottomStart))
            if (menu != null && !faded) CardMenu(menuOpen, pressedAt, onDismiss = { menuOpen = false }, menu)
        }
        Column(Modifier.padding(start = 2.dp, end = 2.dp, bottom = 4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
        }
    }
}

/** A picture filling its card, coming in gently if it [appears] after the card does. */
@Composable
private fun Frame(image: Bitmap, appears: Boolean) {
    val shown = remember { Animatable(if (appears) 0f else 1f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(300)) }
    Image(
        bitmap = image.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown.value },
    )
}

/** Where Continue watching's frame of [video], from where it was left, is kept beside its own. */
private fun leftOffKey(video: LibraryFile) = video.uri.toString() + "#left"

/**
 * Takes a frame of [uri] [at] seconds in (a fifth of the way in for 0) and keeps it under [key].
 * False when libmpv is busy with the player, so the caller stops for now.
 */
private fun generate(context: Context, app: App, uri: String, key: String, at: Double): Boolean {
    if (!MpvOwner.tryAcquire("thumbnails")) return false
    try {
        val start = if (at > 0) at.toInt().toString() else "20%"
        if (ThumbnailGenerator.generate(context, uri, app.thumbnails, start, key)) app.prefs.setThumbnailPosition(key, at)
    } finally {
        MpvOwner.release("thumbnails")
    }
    return true
}

/** The cached frame for a video, kept up to date as thumbnails are generated. */
@Composable
private fun rememberThumbnail(app: App, key: String): android.graphics.Bitmap? {
    var thumbnail by remember(key) { mutableStateOf(app.thumbnails.cached(key)) }
    // reloads only when this video's thumbnail changes
    val version = app.thumbnails.versions[key] ?: 0L
    LaunchedEffect(key, version) {
        thumbnail = withContext(Dispatchers.IO) { app.thumbnails.load(key) }
    }
    return thumbnail
}

/** The artwork a media server has for [copy], once it's been asked for; kept like a video's frame. */
@Composable
private fun rememberArtwork(app: App, copy: ServerCopy): Bitmap? {
    val key = artworkKey(copy)
    var image by remember(key) { mutableStateOf(app.thumbnails.cached(key)) }
    // another card asking for the same picture has it saved by the time this changes
    val version = app.thumbnails.versions[key] ?: 0L
    LaunchedEffect(key, version) {
        if (image != null || copy.item.imageTag == null && copy.account.kind == ServerKind.Jellyfin) return@LaunchedEffect
        image = app.thumbnails.artwork(key, ARTWORK_WIDTH) {
            runCatching { app.servers.server(copy.account)?.image(copy.item.id, ARTWORK_WIDTH) }.getOrNull()
        }
    }
    return image
}

/** Changes with the picture, so a new one is asked for. */
private fun artworkKey(copy: ServerCopy) = "${ServerKeys.of(copy.account, copy.item.id)}|${copy.item.imageTag}"

/** A card is about 200 dp wide, which is up to about 700 px. */
private const val ARTWORK_WIDTH = 640

/** How far a video has been watched: where it was left, how long it is, and whether it's done. */
private data class Played(val position: Double, val duration: Double, val watched: Boolean)

private fun App.played(key: String) = Played(prefs.position(key), prefs.duration(key), prefs.watched(key))

private fun ServerItem.playedState() = Played(if (played) 0.0 else position, runtime ?: 0.0, played)

/**
 * A video: its [thumbnail], how far in, and its name; [detail] in place of its times when given, and
 * with [times] off no line of times at all. A media server's video [fadeIn]s its picture, wears the
 * [source] mark where it's listed among files here, and is [faded] while its server can't be reached:
 * dimmed, and it doesn't open.
 */
@Composable
private fun VideoCard(
    app: App, thumbnail: Bitmap?, title: String, number: Int?,
    played: Played,
    detail: String? = null,
    times: Boolean = true,
    fadeIn: Boolean = false,
    faded: Boolean = false,
    source: ServerKind? = null,
    score: AndroidScore? = null,
    // what a long press offers, if anything, given a way to close it
    menu: (@Composable (close: () -> Unit) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val (position, duration, watched) = played
    val progress = if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f
    val appears = fadeIn && remember { thumbnail == null }

    val scheme = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var pressedAt by remember { mutableStateOf(Offset.Zero) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (faded) Modifier.alpha(0.45f) else Modifier.trackPress { pressedAt = it }
                .combinedClickable(onLongClick = menu?.let { { menuOpen = true } }, onClick = onClick)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(scheme.surfaceVariant)) {
                val image = thumbnail
                if (image != null) {
                    Frame(image, appears)
                    if (number != null) {
                        Text(
                            "$number",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurface,
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                                .background(scheme.background.copy(alpha = 0.82f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                } else {
                    // not seen yet: its place in the folder, quietly, on the plain frame
                    Text(
                        number?.toString() ?: "▶",
                        style = MaterialTheme.typography.headlineMedium,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (menu != null && !faded) CardMenu(menuOpen, pressedAt, onDismiss = { menuOpen = false }, menu)
                // each kind of mark can be turned off in settings, or all of them
                if (watched && app.prefs.showProgress && app.prefs.progressChecks) WatchedMark(Modifier.align(Alignment.TopEnd).padding(8.dp))
                if (progress > 0f && app.prefs.showProgress && app.prefs.videoProgress) ProgressLine(progress, Modifier.align(Alignment.BottomStart))
                if (source != null || score != null) {
                    // as far from the foot as from the side, moving up to stay clear of the progress line
                    val line = progress > 0f && app.prefs.showProgress && app.prefs.videoProgress
                    val lift by animateDpAsState(if (line) 19.dp else 8.dp, label = "marksLift")
                    Row(
                        Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = lift),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (source != null) {
                            Box(Modifier.background(scheme.background.copy(alpha = 0.82f), RoundedCornerShape(6.dp)).padding(5.dp)) {
                                ServiceMark(source, scheme.onSurface)
                            }
                        }
                        score?.let { ScoreMark(it, app.prefs.comprehensionTarget, Modifier) }
                    }
                }
            }
            Column(Modifier.padding(start = 2.dp, end = 2.dp, bottom = 4.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (times || detail != null) Text(
                    when {
                        detail != null -> detail
                        position > 0 && duration > 0 -> "${formatTime(position)} / ${formatTime(duration)}"
                        position > 0 -> "resume ${formatTime(position)}"
                        duration > 0 -> formatTime(duration)
                        else -> " "
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (position > 0 && detail == null) scheme.primary else scheme.onSurfaceVariant,
                )
            }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.4.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 2.dp, top = 6.dp),
    )
}

private fun namesEpisode(title: String) = title.startsWith("Episode ") || Regex("""^S\d+ E\d+""").containsMatchIn(title)

private fun count(n: Int, noun: String) = when (n) {
    0 -> null
    1 -> "1 $noun"
    else -> "$n ${noun}s"
}

/** A folder one level down, as the listing sums it up: its videos, a group for its own and one for each season. */
private class Show(val uri: String, val groups: List<List<LibraryFile>>, val cover: LibraryFile?) {
    val episodes get() = groups.flatten()
}

private suspend fun list(context: Context, prefs: Prefs, folder: LibraryFile): Listing = coroutineScope {
    val all = LibraryFile.list(context, folder)
    val folders = all.filter { it.isDirectory }.sortedWith(compareBy(NaturalOrder) { it.name })
    val videos = all.filter { it.isVideo }.sortedWith(compareBy(NaturalOrder) { it.name })
    // each show and its seasons: enough for "24 videos" and a cover under each show without a slow full
    // scan. The shows are listed side by side, since each one waits on the storage provider.
    val shows = folders.map { child ->
        async(Dispatchers.IO) {
            val files = LibraryFile.list(context, child)
            val episodes = files.filter { it.isVideo }.sortedWith(compareBy(NaturalOrder) { it.name })
            val seasons = files.filter { it.isDirectory }.sortedWith(compareBy(NaturalOrder) { it.name })
                .map { videosUnder(context, it, depth = 2) }
            // a show split into seasons has no videos of its own: take the cover from its first season
            Show(child.uri.toString(), listOf(episodes) + seasons, episodes.firstOrNull() ?: coverIn(context, files))
        }
    }.awaitAll()
    fun share(video: LibraryFile) = video.uri.toString().let { Progress.share(prefs.position(it), prefs.duration(it), prefs.watched(it)) }
    Listing(
        folders, videos, all,
        episodeCounts = shows.associate { it.uri to it.episodes.size },
        watchedCounts = shows.associate { show -> show.uri to show.episodes.count { prefs.watched(it.uri.toString()) } },
        shares = shows.associate { show -> show.uri to show.groups.map { group -> group.map(::share) } },
        covers = shows.mapNotNull { show -> show.cover?.let { show.uri to it } }.toMap(),
    )
}

/** The video stopped partway most recently that's still in the library under [root], or null. Call it off the main thread. */
private fun lastStopped(context: Context, app: App, root: LibraryFile): Resume? =
    app.prefs.recent.asSequence()
        .filter { app.prefs.position(it) > 0 && app.prefs.duration(it) > 0 }
        .firstNotNullOfOrNull { resumeAt(context, app, root, Uri.parse(it)) }

/** The video at [uri] for Continue watching, found by walking down from [root]; null if it isn't in there now. */
private fun resumeAt(context: Context, app: App, root: LibraryFile, uri: Uri): Resume? {
    // one opened from another app, or from a library folder chosen before this one, is in another tree or none
    if (uri.authority != root.uri.authority || !DocumentsContract.isTreeUri(uri) ||
        DocumentsContract.getTreeDocumentId(uri) != DocumentsContract.getTreeDocumentId(root.uri)
    ) return null
    // the documents from the top of the tree down to the video; a provider that can't say gets no card
    val ids = runCatching { DocumentsContract.findDocumentPath(context.contentResolver, uri)?.path }.getOrNull() ?: return null
    val below = ids.drop(ids.indexOf(DocumentsContract.getDocumentId(root.uri)) + 1)
    if (below.isEmpty()) return null
    // each folder on the way is listed, which also says it's still there
    val folders = mutableListOf(root)
    var siblings = LibraryFile.list(context, root)
    for (id in below.dropLast(1)) {
        val next = siblings.firstOrNull { it.isDirectory && DocumentsContract.getDocumentId(it.uri) == id } ?: return null
        folders += next
        siblings = LibraryFile.list(context, next)
    }
    val video = siblings.firstOrNull { it.uri == uri } ?: return null
    val names = siblings.filter { it.isVideo }.map { it.name }.sortedWith(NaturalOrder)
    val title = RecentVideos.title(video.name, names, app.prefs.tidyNames)
    val key = uri.toString()
    val duration = app.prefs.duration(key)
    return Resume(
        video = PlayerVideo.Local(video, siblings, folders),
        show = RecentVideos.show(if (folders.size > 1) app.title(folders.last().name) else null, title),
        title = title,
        left = RecentVideos.timeLeft(duration - app.prefs.position(key)),
        progress = app.prefs.progress(key, duration),
        of = folders.getOrNull(1)?.uri?.toString(),
    )
}

/** What to go on with on the media servers ([serverStops]), with [matches] saying which folder each show is merged with. */
private fun serverResume(app: App, matches: Map<LibraryFile, List<ServerCopy>>): List<Resume> {
    val merged = matches.flatMap { (dir, copies) -> copies.map { (it.account.id to it.item.id) to dir.uri.toString() } }.toMap()
    return serverStops(app.serverLibrary, app.prefs, merged).map { stop ->
        Resume(
            video = PlayerVideo.Server(ServerCopy(stop.account, stop.item)),
            show = stop.show,
            title = stop.title,
            left = RecentVideos.timeLeft(stop.length - stop.position),
            progress = (stop.position / stop.length).toFloat().coerceIn(0f, 1f),
            of = stop.of,
            faded = !app.serverLibrary.reachable(stop.account),
        )
    }
}

/** Local and server videos to go on with ([mergeContinueWatching]). */
private fun continueWatching(app: App, local: List<Resume>, server: List<Resume>): List<Resume> =
    mergeContinueWatching(
        local, server, app.prefs.recent,
        key = { it.video.key },
        of = { it.of },
        mixed = { app.prefs.serverShowsMixed((it.video as PlayerVideo.Server).copy.account.id) },
    )

/** The first video in the subfolders among [files], looking at most [depth] levels down. */
/** The videos in [folder] and the folders under it, at most [depth] levels down, as a show split into seasons has. */
private fun videosUnder(context: Context, folder: LibraryFile, depth: Int = 3): List<LibraryFile> {
    if (depth == 0) return emptyList()
    val files = LibraryFile.list(context, folder).sortedWith(compareBy(NaturalOrder) { it.name })
    return files.filter { it.isVideo } + files.filter { it.isDirectory }.flatMap { videosUnder(context, it, depth - 1) }
}

private fun coverIn(context: Context, files: List<LibraryFile>, depth: Int = 3): LibraryFile? {
    if (depth == 0) return null
    return files.filter { it.isDirectory }.sortedWith(compareBy(NaturalOrder) { it.name })
        .firstNotNullOfOrNull { dir ->
            val children = LibraryFile.list(context, dir)
            children.filter { it.isVideo }.minWithOrNull(compareBy(NaturalOrder) { it.name })
                ?: coverIn(context, children, depth - 1)
        }
}

/** The badge, which says what its figure means when tapped. The rest of the card still plays the video. */
@Composable
private fun ScoreMark(score: AndroidScore, target: Int, modifier: Modifier) {
    val percent = score.percent
    if (percent == null) return ScoreBadge(null, target, modifier)
    Box(modifier) {
        LookupHint(scoreExplanation(percent)) { show -> ScoreBadge(percent, target, Modifier.clickable(onClick = show)) }
    }
}
