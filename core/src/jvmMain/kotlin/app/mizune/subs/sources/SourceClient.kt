package app.mizune.subs.sources

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Asks a [source] for subtitles (see [ShowsAndFiles] for what is asked and how the answers are
 * chosen among). Every call goes over the network: make them off the UI thread.
 *
 * Searches use the user's [token]. Only SubDL's own download endpoint also receives the key,
 * in a header that must never follow redirects.
 */
class SourceClient(
    val source: SubtitleSource,
    private val token: String,
    private val userAgent: String,
    private val open: (String) -> HttpURLConnection = { URI(it).toURL().openConnection() as HttpURLConnection },
) {
    /** The source answered, but not with what was asked for. */
    class Refused(val status: Int, val downloading: Boolean = false) : IOException("The source answered $status") {
        val unsupportedApi get() = status == 404 || status == UNEXPECTED
    }

    /** The source's address isn't one Mizune can use. */
    class BadAddress : IOException("Not a web address")

    private val base: String get() = source.apiBase ?: throw BadAddress()

    /** Throws what [explain] can put into words unless the source answers a search with the token. */
    fun check() {
        if (source.kind == SourceKind.LanguageSearch) {
            if (source.fileBase == null) throw BadAddress()
            // Validate the actual search API using a neutral title, without sending a library title.
            searchByTitle(VideoQuery("test", movie = true), "test")
            return
        }
        val answer = ask(ShowsAndFiles.searchUrl(base, "test"))
        // a page that isn't an API answers with HTML
        if (!answer.trimStart().startsWith("[")) throw Refused(UNEXPECTED)
    }

    fun search(title: String): List<ShowsAndFiles.Entry> = ShowsAndFiles.parseEntries(ask(ShowsAndFiles.searchUrl(base, title)))

    fun files(entry: Long): List<ShowsAndFiles.File> = ShowsAndFiles.parseFiles(ask(ShowsAndFiles.filesUrl(base, entry)))

    internal fun searchByTitle(query: VideoQuery, title: String, id: Long? = null): LanguageSearch.Results {
        fun search(packs: Boolean): LanguageSearch.Results {
            val url = LanguageSearch.url(base, token, query, title, id, packs)
            val body = languageAsk(url)
            val result = LanguageSearch.parse(body, query)
            // Keep unnumbered pack members for the picker only. Never auto-load another episode.
            if (query.episode == null || query.movie || result.files.isNotEmpty()) return result
            return result.copy(seasonFiles = LanguageSearch.parse(body, query.copy(episode = null)).files)
        }
        val exact = search(packs = false)
        if (query.movie || query.episode == null || exact.files.isNotEmpty()) return exact
        // Some sources omit full seasons from an episode search. Keep the episode for local filtering.
        val season = search(packs = true)
        if (season.shows.isEmpty() && season.files.isEmpty() && season.seasonFiles.isEmpty()) return exact
        return season.copy(
            shows = (season.shows + exact.shows).distinctBy { it.id },
            seasonFiles = season.seasonFiles.ifEmpty { exact.seasonFiles },
        )
    }

    /** [file]'s bytes, still packed for ZIPs so the picker can offer a choice. */
    fun download(file: ShowsAndFiles.File): ByteArray {
        val api = URI(source.fileBase ?: throw BadAddress())
        // (a source may give a name with spaces in it as it is)
        val given = runCatching { URI(file.url) }.getOrElse { URI(file.url.replace(" ", "%20")) }
        val url = if (given.isAbsolute) given else api.resolve(given)
        val host = url.host?.lowercase() ?: throw IOException("Not a file of the source's")
        val own = api.host.lowercase()
        if (url.scheme != api.scheme && url.scheme != "https") throw IOException("Not a file of the source's")
        val allowedHost = if (source.kind == SourceKind.LanguageSearch) host == own && url.port == api.port
            else host == own || host.endsWith(".$own") || own.endsWith(".$host")
        if (!allowedHost || url.userInfo != null) throw IOException("Not a file of the source's")
        return connect(url.toASCIIString(), search = false, downloadKey = source.authenticatesDownload(url)) { connection ->
            if (connection.contentLengthLong > LARGEST) throw IOException("Too large for a subtitle file")
            connection.inputStream.use { it.readSubtitle() }
        }
    }

    private fun languageAsk(url: String): String = try {
        ask(url)
    } catch (e: Refused) {
        throw e
    } catch (_: IOException) {
        // Network exceptions may carry the request URL, which contains the key.
        throw IOException("Couldn't reach the subtitle API")
    }

    private fun ask(url: String): String = connect(url, search = true) { it.inputStream.use { input -> input.readBytes().decodeToString() } }

    private fun <T> connect(url: String, search: Boolean, downloadKey: Boolean = false, read: (HttpURLConnection) -> T): T {
        val connection = open(url)
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        // (so a redirect can't carry the token to another site)
        connection.instanceFollowRedirects = !search && !downloadKey
        connection.setRequestProperty("User-Agent", userAgent)
        if (search) connection.setRequestProperty("Accept", "application/json")
        if (search && source.kind == SourceKind.ShowsAndFiles) connection.setRequestProperty("Authorization", token)
        if (downloadKey) connection.setRequestProperty("x-api-key", token)
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw Refused(status, downloading = !search)
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** Not an HTTP status: what [check] throws when the answer isn't the API's. */
        internal const val UNEXPECTED = -1

        /** What to tell the user when a call to [source] failed. */
        fun explain(error: Throwable, source: String): String = when {
            error is BadAddress -> "$source's address isn't a web address."
            error is Refused && error.downloading && error.status in listOf(401, 403) ->
                "$source denied the subtitle download (${error.status}). Check the download address or try another file."
            error is Refused && (error.status == 401 || error.status == 403) -> "$source didn't accept the token."
            error is Refused && error.status == 404 -> "$source doesn't have the kind of API Mizune knows at that address."
            error is Refused && error.status == 429 -> "$source is asking Mizune to slow down. Try again in a minute."
            error is Refused && error.status == UNEXPECTED -> "$source doesn't have the kind of API Mizune knows at that address."
            error is Refused -> "$source answered with an error (${error.status})."
            else -> "Couldn't reach $source."
        }
    }
}

private const val LARGEST = 8 * 1024 * 1024

/** Also bounds each decompressed ZIP entry. Android 11 and 12 have no readNBytes. */
internal fun InputStream.readSubtitle(remaining: Int = LARGEST): ByteArray {
    val limit = minOf(remaining, LARGEST)
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > limit) throw IOException("Too large for a subtitle file")
        out.write(buffer, 0, read)
    }
}
