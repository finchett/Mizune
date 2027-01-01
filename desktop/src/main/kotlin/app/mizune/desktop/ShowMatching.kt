package app.mizune.desktop

import app.mizune.ui.tr
import app.mizune.library.NaturalOrder
import app.mizune.ui.episodeLabel
import app.mizune.library.isVideoName
import app.mizune.servers.LocalLibrary
import app.mizune.servers.LocalShow
import app.mizune.servers.ServerCopy
import app.mizune.servers.ShowPages
import app.mizune.servers.localShows
import java.io.File

/** The library's files and folders, as [ShowPages] sees them. */
internal object DiskLibrary : LocalLibrary<File, File> {
    override fun videos(folder: File) = videosIn(folder)
    override fun folders(folder: File) = foldersIn(folder)
    override fun name(folder: File): String = folder.name
    override fun id(folder: File): String = folder.path
    override fun fileName(file: File): String = file.name
    override fun key(file: File): String = file.absolutePath
}

/** The library's pages with this app's servers and settings. */
internal fun showPages(app: DesktopApp): ShowPages<File, File> = ShowPages(
    app.serverLibrary, DiskLibrary,
    mixed = app.settings::serverShowsMixed,
    title = { app.settings.title(it) },
    tidy = { app.settings.tidyNames },
    episodeLabel = ::episodeLabel,
    device = when {
        isMac -> tr("this Mac")
        isWindows -> tr("this PC")
        else -> tr("this computer")
    },
)

/** The folders at the top of the library at [root]. Reads the disk, so keep it off the UI thread where possible. */
internal fun localShows(root: File?): List<LocalShow<File>> = localShows(DiskLibrary, root?.let(::foldersIn).orEmpty())

internal fun videosIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isFile && !it.isHidden && isVideoName(it.name) }
        .sortedWith(compareBy(NaturalOrder) { it.name })

internal fun foldersIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }.sortedWith(compareBy(NaturalOrder) { it.name })

/** The videos in [folder] and the folders under it, at most [depth] levels down, as a show split into seasons has. */
internal fun videosUnder(folder: File, depth: Int = 3): List<File> =
    if (depth == 0) emptyList() else videosIn(folder) + foldersIn(folder).flatMap { videosUnder(it, depth - 1) }

/** As [ShowPages.showMatches]. */
internal fun showMatches(app: DesktopApp, shows: List<LocalShow<File>>): Map<File, List<ServerCopy>> =
    showPages(app).showMatches(shows)
