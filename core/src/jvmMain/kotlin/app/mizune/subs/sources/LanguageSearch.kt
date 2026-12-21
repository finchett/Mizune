package app.mizune.subs.sources

import app.mizune.subs.SubtitleFiles
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** The title search API, including individual files from season packs. */
internal object LanguageSearch {
    data class Results(
        val shows: List<ShowsAndFiles.Entry>,
        val files: List<ShowsAndFiles.File>,
        val seasonFiles: List<ShowsAndFiles.File> = emptyList(),
    )

    fun url(base: String, token: String, query: VideoQuery, title: String, id: Long?, packs: Boolean): String {
        val parameters = buildList {
            add("api_key" to token)
            add(if (id == null) "film_name" to title else "sd_id" to id.toString())
            add("type" to if (query.movie) "movie" else "tv")
            query.language?.let { add("languages" to it.uppercase()) }
            add("unpack" to "1")
            add("subs_per_page" to "30")
            if (!query.movie) {
                query.season?.let { add("season_number" to it.toString()) }
                if (packs) add("full_season" to "1") else query.episode?.let { add("episode_number" to it.toString()) }
            }
        }
        return "$base/subtitles?" + parameters.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value, "UTF-8")}"
        }
    }

    fun parse(body: String, query: VideoQuery): Results {
        val episode = query.episode.takeUnless { query.movie }
        val season = query.season.takeUnless { query.movie }
        val json = runCatching { JSONObject(body) }.getOrElse { throw SourceClient.Refused(SourceClient.UNEXPECTED) }
        if (!json.optBoolean("status")) {
            val error = json.optString("error").lowercase().replace('_', ' ')
            return when {
                "key" in error || "unauthorized" in error || "not authorized" in error -> throw SourceClient.Refused(401)
                "can't find" in error || "not found" in error || "no subtitles" in error -> Results(emptyList(), emptyList())
                else -> throw SourceClient.Refused(SourceClient.UNEXPECTED)
            }
        }
        val shows = json.optJSONArray("results").objects().mapNotNull { entry ->
            val id = entry.optLong("sd_id", -1)
            val name = entry.optString("name")
            if (id < 0 || name.isBlank()) null else ShowsAndFiles.Entry(id, name, movie = entry.optString("type") == "movie")
        }
        val files = json.optJSONArray("subtitles").objects().flatMap { subtitle ->
            val unpacked = subtitle.optJSONArray("unpack_files").objects()
            val release = subtitle.optString("name").ifBlank { subtitle.optString("release_name") }
            val from = subtitle.number("episode_from")
            val end = subtitle.number("episode_end")
            val pack = subtitle.optBoolean("full_season") || unpacked.size > 1 || (from != null && end != null && end > from)
            if (episode != null && from != null && end != null && end > from && episode !in from..end) return@flatMap emptyList()
            if (unpacked.isNotEmpty()) {
                // A pack whose files were all filtered out must not reappear as a ZIP.
                unpacked.mapNotNull { file ->
                    val name = file.optString("name")
                    val url = file.downloadUrl()
                    val tag = file.language() ?: subtitle.language()
                    val fileSeason = file.number("season") ?: ShowsAndFiles.seasonInFileName(name) ?: subtitle.number("season")
                    val fileEpisode = file.number("episode")?.takeIf { it > 0 } ?: ShowsAndFiles.episodeInFileName(name)
                        ?: subtitle.number("episode")?.takeUnless { pack }
                    if (name.substringAfterLast('.').lowercase() !in SubtitleFiles.SUBTITLE_EXTENSIONS ||
                        url.isBlank() ||
                        (season != null && fileSeason != null && season != fileSeason) ||
                        (episode != null && (pack || fileEpisode != null) && episode != fileEpisode)
                    ) null else ShowsAndFiles.File(
                        name, url, file.optLong("size"), tag, episode = fileEpisode, season = fileSeason,
                        pack = release.takeIf { pack }?.ifBlank { "Season pack" },
                    )
                }
            } else {
                val url = subtitle.downloadUrl()
                val tag = subtitle.language()
                val fileSeason = subtitle.number("season") ?: ShowsAndFiles.seasonInFileName(release)
                val fileEpisode = if (pack) null else subtitle.number("episode")?.takeIf { it > 0 } ?: ShowsAndFiles.episodeInFileName(release)
                if (url.isBlank() || release.isBlank() ||
                    (season != null && fileSeason != null && season != fileSeason) ||
                    (episode != null && fileEpisode != null && episode != fileEpisode)
                ) emptyList() else {
                    listOf(ShowsAndFiles.File(release, url, language = tag, archive = true, episode = fileEpisode, season = fileSeason, pack = release.takeIf { pack }))
                }
            }
        }.distinctBy { it.url }
        return Results(shows, files)
    }

    // SubDL echoes the key in file links. Keep it out of the picker and download URLs.
    private fun JSONObject.downloadUrl(): String {
        val url = optString("url")
        if ('?' !in url) return url
        val parameters = url.substringAfter('?').split('&').filterNot { it.substringBefore('=').equals("api_key", true) }
        return url.substringBefore('?') + if (parameters.isEmpty()) "" else "?" + parameters.joinToString("&")
    }

    private fun JSONObject.number(field: String) = optInt(field, -1).takeIf { it >= 0 }

    private fun JSONObject.language(): String? {
        val tag = if (isNull("language")) return null else optString("language")
        return SubtitleFiles.LANGUAGES.firstOrNull { it.name.equals(tag, ignoreCase = true) }?.code
            ?: SubtitleFiles.codeForTag(tag)
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
}
