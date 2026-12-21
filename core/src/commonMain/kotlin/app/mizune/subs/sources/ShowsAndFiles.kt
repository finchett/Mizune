package app.mizune.subs.sources

import app.mizune.boolean
import app.mizune.long
import app.mizune.obj
import app.mizune.parseJson
import app.mizune.string
import app.mizune.subs.SubtitleFiles
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * A subtitle source's API of the kind that lists shows, each with its files: a show is searched for
 * by name, its files are listed, and one is downloaded. Every request but the download carries the
 * user's own token.
 *
 * This is the part with no network in it: what to ask for, reading the answers, and choosing among
 * them.
 */
object ShowsAndFiles {
    /** A show (or one season of it, or a film) with subtitle files. */
    data class Entry(
        val id: Long,
        /** In Latin letters, as it is said in Japanese. */
        val name: String,
        val englishName: String? = null,
        val japaneseName: String? = null,
        val movie: Boolean = false,
    ) {
        val names get() = listOfNotNull(name, englishName, japaneseName).filter { it.isNotBlank() }
    }

    data class File(
        val name: String,
        val url: String,
        val size: Long = 0,
        val language: String? = null,
        val archive: Boolean = name.endsWith(".zip", true) || url.substringBefore('?').endsWith(".zip", true),
        val episode: Int? = episodeInFileName(name),
        val season: Int? = seasonInFileName(name),
        val pack: String? = null,
    )

    /**
     * Where the API is, from the address the user gave: the site's own address has `/api` added,
     * and one that already ends in it is kept. Null when it isn't a web address.
     */
    fun apiBase(address: String): String? {
        var base = address.trim().trimEnd('/')
        if (base.isEmpty()) return null
        if (!base.contains("://")) base = "https://$base"
        val scheme = base.substringBefore("://").lowercase()
        if (scheme != "https" && scheme != "http") return null
        val host = base.substringAfter("://").substringBefore('/').substringBefore('?')
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        base = base.substringBefore('?').substringBefore('#').trimEnd('/')
        return if (base.endsWith("/api")) base else "$base/api"
    }

    /**
     * What to search for, in turn, until something comes back: a search wants the name much as
     * the source writes it, and a video's can differ in small ways ("Journey's" with a straight
     * apostrophe where the source has a curly one, a subtitle after a colon).
     */
    fun searchQueries(title: String): List<String> {
        val whole = title.trim()
        val curly = whole.replace('\'', '’')
        val straight = whole.replace('’', '\'').replace('‘', '\'')
        val plain = whole.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        val head = whole.split(":", "：", " - ", "–", "—").first().trim()
        return listOf(whole, curly, straight, plain, head).filter { it.isNotEmpty() }.distinct()
    }

    fun searchUrl(base: String, title: String) = "$base/entries/search?query=${encode(title.trim())}"

    fun filesUrl(base: String, entry: Long) = "$base/entries/$entry/files"

    fun parseEntries(json: String): List<Entry> = (parseJson(json) as? JsonArray).orEmpty().mapNotNull { item ->
        val entry = item as? JsonObject ?: return@mapNotNull null
        val id = entry["id"].long() ?: return@mapNotNull null
        Entry(
            id = id,
            name = entry.string("name"),
            englishName = entry.string("english_name").ifBlank { null },
            japaneseName = entry.string("japanese_name").ifBlank { null },
            movie = entry.obj("flags")?.get("movie").boolean() == true,
        )
    }

    fun parseFiles(json: String): List<File> = (parseJson(json) as? JsonArray).orEmpty().mapNotNull { item ->
        val file = item as? JsonObject ?: return@mapNotNull null
        val url = file.string("url").ifBlank { return@mapNotNull null }
        val declared = file.string("language").trim()
        val language = SubtitleFiles.LANGUAGES.firstOrNull {
            it.code == SubtitleFiles.codeForTag(declared) || it.name.equals(declared, ignoreCase = true)
        }?.code
        File(file.string("name").ifBlank { url.substringAfterLast('/') }, url, file["size"].long() ?: 0, language)
    }

    /**
     * The episode a subtitle file's [name] is for, or null when it doesn't say: `S01E09`,
     * `Show - 09 (…)`, `[09]`, `E09`, `第9話`. Picture sizes, codecs and checksums aren't read as one.
     */
    fun episodeInFileName(name: String): Int? =
        FILE_EPISODE.firstNotNullOfOrNull { it.find(name)?.groupValues?.get(1)?.toIntOrNull() }

    fun seasonInFileName(name: String): Int? = FILE_SEASON.find(name)?.groupValues?.get(1)?.toIntOrNull()

    /** Include whole-season ZIPs after individual episode files. */
    fun filesForEpisode(files: List<File>, number: Int, season: Int? = null): List<File> = files.filter {
        (it.season == null || season == null || it.season == season) &&
            (it.episode == number || (it.archive && it.episode == null))
    }

    /**
     * [entries] with the likeliest for [title] and [season] first. A source lists each season of a
     * show as its own entry, named for it ("… Season 2", "… 2nd Season"), so a later season looks
     * for its number in the name and a first season for a name with none. Otherwise the source's
     * own order, which is by how well the name matched, is kept.
     */
    fun rankEntries(entries: List<Entry>, title: String, season: Int?): List<Entry> {
        val wanted = fold(title)
        return entries.withIndex().sortedWith(
            compareBy<IndexedValue<Entry>> { (_, entry) ->
                val named = seasonNamed(entry)
                when {
                    season == null -> 0
                    season <= 1 -> if (named == null || named == 1) 0 else 1
                    else -> if (named == season) 0 else if (named == null) 1 else 2
                }
            }.thenBy { (_, entry) -> if (entry.names.any { fold(it) == wanted }) 0 else 1 }
                .thenBy { it.index },
        ).map { it.value }
    }

    /** Whether any of the entry's names matches the searched title after folding punctuation and case. */
    fun matchesTitle(entry: Entry, title: String): Boolean {
        val wanted = fold(title)
        return wanted.isNotEmpty() && entry.names.any { fold(it) == wanted }
    }

    /**
     * The files of [files] Mizune can read, best first: plain text ones before styled ones, then
     * as listed. ZIPs come last because they may contain a whole season.
     */
    fun rankFiles(files: List<File>): List<File> = files
        .filter { it.archive || it.name.substringAfterLast('.', "").lowercase() in SubtitleFiles.SUBTITLE_EXTENSIONS }
        .withIndex()
        .sortedWith(
            compareBy<IndexedValue<File>> { it.value.archive }
                .thenBy { it.value.name.substringAfterLast('.').lowercase() in STYLED }
                .thenBy { it.index },
        )
        .map { it.value }

    /**
     * Whether subtitles whose last line ends at [lastLineEnd] seconds can be for a video [duration]
     * seconds long. Ones for another cut of the episode, or for another episode altogether, mostly
     * give themselves away by running past the end or stopping far short of it.
     */
    fun fits(lastLineEnd: Double, duration: Double): Boolean {
        if (duration <= 0) return true
        return lastLineEnd <= duration + 20 && lastLineEnd >= duration * 0.6
    }

    private fun seasonNamed(entry: Entry): Int? = entry.names.firstNotNullOfOrNull { name ->
        SEASON_IN_NAME.firstNotNullOfOrNull { it.find(name)?.groupValues?.get(1)?.toIntOrNull() }
    }

    // letters and digits only, so punctuation and spacing don't count
    private fun fold(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    private fun encode(text: String) = buildString {
        for (byte in text.encodeToByteArray()) {
            val char = byte.toInt().toChar()
            if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.~") {
                append(char)
            } else {
                append('%')
                append(HEX[(byte.toInt() shr 4) and 0xF])
                append(HEX[byte.toInt() and 0xF])
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"
    private val STYLED = setOf("ass", "ssa")
    private val FILE_SEASON = Regex("""(?<![A-Za-z0-9])(?:S(?:eason)?[ ._-]*)(\d{1,2})(?=E\d|[^A-Za-z0-9]|$)""", RegexOption.IGNORE_CASE)
    private val FILE_EPISODE = listOf(
        Regex("""(?<![A-Za-z0-9])Episode[ ._-]*(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE),
        Regex("""S\d{1,2}\s*E(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE),
        Regex("""\s[-–]\s(\d{1,4})(?:v\d)?(?=[\s.\[(「]|$)"""),
        Regex("""\[(\d{1,4})(?:v\d)?\]"""),
        Regex("""(?<![A-Za-z0-9])EP?\.?\s?(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE),
        Regex("""第\s*(\d{1,4})\s*話"""),
        Regex("""^(\d{1,3})(?=[. _-]|$)"""),
    )
    private val SEASON_IN_NAME = listOf(
        Regex("""\bSeason\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(\d{1,2})(?:st|nd|rd|th)\s+Season\b""", RegexOption.IGNORE_CASE),
        Regex("""\bPart\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE),
        Regex("""第\s*(\d{1,2})\s*期"""),
        Regex("""\s(\d)$"""),
    )
}
