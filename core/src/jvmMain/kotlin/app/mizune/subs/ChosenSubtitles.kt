package app.mizune.subs

import java.io.File
import java.security.MessageDigest

/**
 * The subtitle files chosen for each video, whatever their names: picked from the device or
 * downloaded from a subtitle source. Each is copied into [folder], so it plays even once the
 * original has moved, and is read with the video's own tracks every time it opens.
 */
class ChosenSubtitles(private val folder: File) {
    /** A chosen file, in the order they were chosen. */
    fun files(videoKey: String): List<File> = dir(videoKey).listFiles().orEmpty()
        .filter { it.isFile && !it.name.startsWith(".") }
        .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })

    /** Replaces a file of the same name unless it belongs to a different language. */
    @Synchronized
    fun add(videoKey: String, name: String, bytes: ByteArray, languages: List<String> = emptyList()): File {
        val dir = dir(videoKey)
        dir.mkdirs()
        val target = destination(File(dir, safeName(name)), bytes, languages)
        val latest = files(videoKey).lastOrNull()?.lastModified() ?: 0L
        val part = File(dir, ".${target.name}.part")
        part.writeBytes(bytes)
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        // Consecutive picks can land in the same millisecond.
        target.setLastModified(maxOf(System.currentTimeMillis(), latest + 1))
        return target
    }

    // Different language folders often contain identically named files. Keep the first one's
    // name (and its saved choice and timing) and label the new copy only on a collision.
    private fun destination(file: File, bytes: ByteArray, languages: List<String>): File {
        if (!file.isFile) return file
        fun language(content: ByteArray): String? {
            val track = read(file.name, content, languages) ?: return null
            return SubtitleFiles.effectiveLanguage(track) ?: LanguageDetector.shortLanguage(track)
        }
        val incoming = language(bytes) ?: return file
        val existing = language(file.readBytes()) ?: return file
        if (incoming == existing) return file
        return File(file.parentFile, safeName("${file.nameWithoutExtension}.$incoming.${file.extension}"))
    }

    fun remove(videoKey: String, name: String) {
        File(dir(videoKey), safeName(name)).delete()
    }

    /** Whether the subtitle sources have been looked through for this video already. */
    fun looked(videoKey: String): Boolean = File(dir(videoKey), LOOKED).exists()

    fun markLooked(videoKey: String) {
        val dir = dir(videoKey)
        dir.mkdirs()
        File(dir, LOOKED).writeText("")
    }

    /**
     * The chosen files as tracks; [languages] (the target and peek language) help tell what their
     * bytes are in. One that can't be read is left out.
     */
    fun tracks(videoKey: String, languages: List<String>): List<SubtitleTrack> = files(videoKey).mapNotNull { file ->
        runCatching { read(file.name, file.readBytes(), languages) }.getOrNull()
    }

    /** What the chosen files are, which changes when they do. */
    fun identities(videoKey: String): List<String> = files(videoKey).map { "${it.absolutePath}|${it.length()}|${it.lastModified()}" }

    private fun dir(videoKey: String) = File(folder, hash(videoKey))

    companion object {
        private const val LOOKED = ".looked"

        /** [bytes] of a file called [name] as a track, or null when there's nothing in it to show. */
        fun read(name: String, bytes: ByteArray, languages: List<String>): SubtitleTrack? =
            SubtitleFiles.parseSidecar(name, SubtitleEncoding.decode(bytes, name, languages))?.copy(chosen = true)

        /** Whether [name] is a subtitle file Mizune can read, by its extension. */
        fun readable(name: String) = name.substringAfterLast('.', "").lowercase() in SubtitleFiles.SUBTITLE_EXTENSIONS

        private fun hash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        // a name from elsewhere becomes a file's name here: nothing that could leave the folder
        fun safeName(name: String): String {
            val cleaned = name.map { if (it == '/' || it == '\\' || it == ':' || it.isISOControl()) '_' else it }
                .joinToString("").trim().trimStart('.')
            val extension = cleaned.substringAfterLast('.', "")
            // Preserve the language when long release names have to be shortened.
            val tag = SubtitleFiles.sidecarLanguageTag(cleaned)?.let { ".$it" }.orEmpty()
            val stem = cleaned.substringBeforeLast('.').removeSuffix(tag).ifEmpty { "subtitles" }
            val base = stem.take((120 - tag.length).coerceAtLeast(1)) + tag
            return if (extension.isEmpty()) base else "$base.$extension"
        }
    }
}
