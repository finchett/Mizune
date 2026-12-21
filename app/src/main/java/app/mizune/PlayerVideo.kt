package app.mizune

import app.mizune.library.LibraryFile
import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerKeys

/** What the player can be given: a file on the phone, or a video on a media server. */
sealed interface PlayerVideo {
    /** What its progress and choices are kept under. */
    val key: String

    val name: String

    /**
     * [file], with the [siblings] in its folder, among which are its sidecar subtitles. [folders]
     * lead from the library to that folder, and are empty for one opened from another app.
     */
    data class Local(
        val file: LibraryFile,
        val siblings: List<LibraryFile>,
        val folders: List<LibraryFile> = emptyList(),
    ) : PlayerVideo {
        override val key: String get() = file.uri.toString()
        override val name: String get() = file.name
    }

    /** [fromStart]: from the beginning, whatever was kept of where it was left. */
    data class Server(val copy: ServerCopy, val fromStart: Boolean = false) : PlayerVideo {
        override val key: String get() = ServerKeys.of(copy.account, copy.item.id)
        override val name: String get() = copy.item.name
    }
}
