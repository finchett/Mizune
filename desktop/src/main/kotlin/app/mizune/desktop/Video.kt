package app.mizune.desktop

import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKeys
import java.io.File

/** A video as the player and library hand it around. */
sealed interface Video {
    /** What [Settings] keeps the video's progress and track choices under. */
    val key: String
    /** What mpv is given to load it. */
    val source: String
    val name: String
    val nameWithoutExtension: String
}

/** A video in a file on this computer. */
data class LocalVideo(val file: File) : Video {
    override val key: String get() = file.absolutePath
    override val source: String get() = file.absolutePath
    override val name: String get() = file.name
    override val nameWithoutExtension: String get() = file.nameWithoutExtension
}

/**
 * A video on a media server. The library also asks for a show's, season's or folder's picture with
 * one of these.
 */
data class ServerVideo(val account: ServerAccount, val item: ServerItem) : Video {
    override val key: String get() = ServerKeys.of(account, item.id)
    override val source: String get() = error("A video on a media server can't be played yet")
    override val name: String get() = item.name
    override val nameWithoutExtension: String get() = item.name
}
