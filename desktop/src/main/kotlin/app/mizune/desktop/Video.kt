package app.mizune.desktop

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
