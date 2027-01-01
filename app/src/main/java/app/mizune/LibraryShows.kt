package app.mizune

import android.content.Context
import app.mizune.library.LibraryFile
import app.mizune.library.NaturalOrder
import app.mizune.ui.episodeLabel
import app.mizune.library.Titles
import app.mizune.library.isVideoName
import app.mizune.servers.LocalLibrary
import app.mizune.servers.NextVideo
import app.mizune.servers.Playing
import app.mizune.servers.ServerCopy
import app.mizune.servers.ShowPages
import app.mizune.servers.localShows
import app.mizune.servers.seasonNumber

/**
 * The phone's folders as media servers' show pages see them. Listing asks the storage provider, so
 * keep the calls that list off the main thread; what's listed is remembered, with the folders it
 * was reached through, for as long as this lasts.
 */
class PhoneLibrary(private val context: Context) : LocalLibrary<LibraryFile, LibraryFile> {
    private val listed = HashMap<String, List<LibraryFile>>()
    private val parents = HashMap<String, LibraryFile>()

    private fun list(folder: LibraryFile): List<LibraryFile> = synchronized(listed) {
        listed.getOrPut(folder.uri.toString()) {
            LibraryFile.list(context, folder).sortedWith(compareBy(NaturalOrder) { it.name }).onEach {
                parents[it.uri.toString()] = folder
            }
        }
    }

    override fun videos(folder: LibraryFile) = list(folder).filter { it.isVideo }

    override fun folders(folder: LibraryFile) = list(folder).filter { it.isDirectory }

    override fun name(folder: LibraryFile) = folder.name

    override fun id(folder: LibraryFile) = folder.uri.toString()

    override fun fileName(file: LibraryFile) = file.name

    override fun key(file: LibraryFile) = file.uri.toString()

    /** [file], found by listing, as something to play: with its folder's files and the way there. */
    fun video(file: LibraryFile): PlayerVideo.Local {
        val folders = generateSequence(parents[file.uri.toString()]) { parents[it.uri.toString()] }.toList().reversed()
        return PlayerVideo.Local(file, folders.lastOrNull()?.let(::list).orEmpty(), folders)
    }
}

/** The library's pages with this app's servers and settings. */
fun App.showPages(library: PhoneLibrary): ShowPages<LibraryFile, LibraryFile> = ShowPages(
    serverLibrary, library,
    mixed = prefs::serverShowsMixed,
    title = ::title,
    tidy = { prefs.tidyNames },
    episodeLabel = ::episodeLabel,
    device = "this phone",
)

/** How a file or folder called [name] is shown. */
fun App.title(name: String): String =
    if (prefs.tidyNames) Titles.clean(name) else if (isVideoName(name)) name.substringBeforeLast('.') else name

/**
 * What follows [video] where a media server has a say: the next of its show's pages, or null for
 * the last one, a film, or a video the servers have nothing to do with and which goes on through
 * its folder ([Followed.folder]). Blocks.
 */
fun App.following(context: Context, video: PlayerVideo): Followed {
    // without servers a video goes on through its folder
    if (video is PlayerVideo.Local && servers.accounts.isEmpty()) return Followed(null, folder = true)
    val library = PhoneLibrary(context)
    val pages = showPages(library)
    val root = prefs.libraryTreeUri?.let { LibraryFile.root(android.net.Uri.parse(it)) }
    fun shows() = root?.let { localShows(library, library.folders(it)) }.orEmpty()
    fun NextVideo<LibraryFile>.video() = when (this) {
        is NextVideo.Local -> library.video(file)
        is NextVideo.Server -> PlayerVideo.Server(copy)
    }
    return when (video) {
        is PlayerVideo.Server -> Followed(pages.nextEpisode(video.copy, ::shows)?.video(), folder = false)
        is PlayerVideo.Local -> {
            val show = showFolder(video) ?: return Followed(null, folder = true)
            val matched = pages.loadShowMatches(shows())
            val entry = matched.entries.firstOrNull { it.key.uri == show.uri } ?: return Followed(null, folder = true)
            val copies: List<ServerCopy> = entry.value
            val next = pages.nextInShow(entry.key, copies, Playing.Local(video.file, video.folders.last()))
            if (next == null) Followed(null, folder = true) else Followed(next.video?.video(), folder = false)
        }
    }
}

/** [next] to play; with [folder] the video goes on through its own folder instead. */
class Followed(val next: PlayerVideo?, val folder: Boolean)

/** The folder of the show [video] is an episode of: one at the top of the library, or a season's folder in one. */
private fun showFolder(video: PlayerVideo.Local): LibraryFile? = when {
    video.folders.size == 2 -> video.folders[1]
    video.folders.size == 3 && seasonNumber(video.folders[2].name) != null -> video.folders[1]
    else -> null
}

/** The video after [video] in its folder, in the order the library lists them, or null for the last. */
fun nextInFolder(video: PlayerVideo.Local): PlayerVideo.Local? {
    val videos = video.siblings.filter { it.isVideo }.sortedWith(compareBy(NaturalOrder) { it.name })
    val index = videos.indexOfFirst { it.uri == video.file.uri }
    return if (index >= 0) videos.getOrNull(index + 1)?.let { PlayerVideo.Local(it, video.siblings, video.folders) } else null
}
