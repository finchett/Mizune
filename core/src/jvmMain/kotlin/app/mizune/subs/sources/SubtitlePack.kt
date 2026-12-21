package app.mizune.subs.sources

import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.SubtitleFiles
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** A season ZIP, read in memory. Entry paths are labels only, never paths to write to. */
class SubtitlePack private constructor(val files: List<Member>) {
    class Member(val path: String, val bytes: ByteArray) {
        val name = path.substringAfterLast('/')
        val episode = ShowsAndFiles.episodeInFileName(name)
        val season = ShowsAndFiles.seasonInFileName(name) ?: ShowsAndFiles.seasonInFileName(path)
        val language = SubtitleFiles.codeForTag(SubtitleFiles.sidecarLanguageTag(name))
            ?.takeIf { SubtitleFiles.language(it) != null }
            ?: path.split('/').dropLast(1).asReversed().firstNotNullOfOrNull { folder ->
                SubtitleFiles.LANGUAGES.firstOrNull {
                    it.code == SubtitleFiles.codeForTag(folder) || it.name.equals(folder, true)
                }?.code
            }

        // Preserve the language of e.g. English/03.srt after discarding the directory.
        val filename = if (language == null || SubtitleFiles.codeForTag(SubtitleFiles.sidecarLanguageTag(name)) == language) name
            else "${name.substringBeforeLast('.')}.$language.${name.substringAfterLast('.')}"
    }

    /** Never guess between releases, languages or different seasons of the same episode. */
    fun matches(query: VideoQuery, language: String?): List<Member> = files.filter {
        (it.season == null || query.season == null || it.season == query.season) &&
            (it.language == null || language == null || it.language == language) &&
            (query.episode == null || it.episode == query.episode || (files.size == 1 && it.episode == null))
    }

    class Invalid(message: String) : IOException(message)

    companion object {
        fun read(input: InputStream): SubtitlePack {
            val files = mutableListOf<Member>()
            var remaining = 24 * 1024 * 1024
            ZipInputStream(input).use { zip ->
                var count = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++count > 300) throw Invalid("Too many entries in the subtitle ZIP.")
                    // Count every decompressed byte, including non-subtitle entries.
                    val bytes = zip.readSubtitle(remaining)
                    remaining -= bytes.size
                    val path = entry.name.replace('\\', '/')
                    if (entry.isDirectory || path.startsWith("__MACOSX/") || path.substringAfterLast('/').startsWith(".") ||
                        bytes.isEmpty() || !ChosenSubtitles.readable(path)
                    ) continue
                    files += Member(path, bytes)
                }
            }
            if (files.isEmpty()) throw Invalid("No SRT, ASS, SSA or VTT files in this ZIP.")
            return SubtitlePack(files.sortedWith(compareBy({ it.season }, { it.episode }, { it.path })))
        }
    }
}
