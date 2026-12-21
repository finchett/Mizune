package app.mizune.subs.sources

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** The kinds of API a subtitle source can have. */
enum class SourceKind {
    /** Shows searched for by name, each with its files (see [ShowsAndFiles]). */
    ShowsAndFiles,
    /** SubDL-compatible title searches. The enum name is kept for saved settings. */
    LanguageSearch,
}

/**
 * A site the user added to look for subtitles on, by its [address], with a token of theirs that is
 * kept apart from this (see [SubtitleSources]). [name] is what Mizune calls it.
 */
data class SubtitleSource(
    val id: String,
    val name: String,
    val address: String,
    val kind: SourceKind = suggestedKind(address) ?: SourceKind.ShowsAndFiles,
    val downloadAddress: String? = null,
    val tags: List<String> = emptyList(),
) {
    /** Where its API is, or null when [address] isn't a web address. */
    val apiBase: String? get() = when (kind) {
        SourceKind.ShowsAndFiles -> ShowsAndFiles.apiBase(address)
        SourceKind.LanguageSearch -> languageSearchBase(address)
    }

    val fileBase: String? get() = when {
        // Earlier setups sometimes repeated SubDL's API host in the download field.
        // Use its authenticated file host for those entries, including ones already saved.
        apiBase == SUBDL_API && (downloadAddress.isNullOrBlank() || suggestedKind(downloadAddress) == SourceKind.LanguageSearch) -> SUBDL_FILES
        !downloadAddress.isNullOrBlank() -> webBase(downloadAddress)
        else -> apiBase
    }

    /** Only SubDL's own API can authorize a download from its official HTTPS endpoint. */
    internal fun authenticatesDownload(url: URI): Boolean =
        apiBase == SUBDL_API && url.scheme == "https" && url.host.equals("dl.subdl.com", ignoreCase = true) &&
            (url.port == -1 || url.port == 443) && url.path.startsWith("/subtitle/")

    /** What its token is kept under. */
    val secretId: String get() = "subtitle-source:$id"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("address", address)
        .put("kind", kind.name)
        .put("downloadAddress", downloadAddress)
        .put("tags", JSONArray(tags))

    companion object {
        private const val SUBDL_API = "https://api.subdl.com/api/v1"

        private const val SUBDL_FILES = "https://dl.subdl.com"

        // Only the public service uses this separate host. Custom servers keep their own origin.
        fun defaultDownloadAddress(address: String): String? =
            SUBDL_FILES.takeIf { languageSearchBase(address) == SUBDL_API }

        fun fromJson(json: JSONObject) = SubtitleSource(
            id = json.getString("id"),
            name = json.getString("name"),
            address = json.getString("address"),
            kind = runCatching { SourceKind.valueOf(json.optString("kind")) }.getOrNull()
                ?: suggestedKind(json.getString("address")) ?: SourceKind.ShowsAndFiles,
            downloadAddress = json.optString("downloadAddress").takeIf { it.isNotBlank() },
            tags = json.optJSONArray("tags")?.let { tags -> List(tags.length()) { tags.getString(it) } }.orEmpty(),
        )

        fun webBase(address: String): String? {
            val value = address.trim().trimEnd('/')
            val uri = runCatching { URI(if ("://" in value) value else "https://$value") }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val allowed = uri.scheme == "https" || uri.scheme == "http" && host in setOf("127.0.0.1", "localhost", "[::1]")
            return uri.toASCIIString().takeIf { allowed && uri.userInfo == null && uri.query == null && uri.fragment == null }
        }

        /** A path like /api/v1 alone tells us nothing about the site's protocol. */
        fun suggestedKind(address: String): SourceKind? =
            SourceKind.LanguageSearch.takeIf { webBase(address)?.let(::isSubDL) == true }

        private fun isSubDL(base: String): Boolean {
            val uri = URI(base)
            return uri.host.lowercase() in setOf("subdl.com", "www.subdl.com", "api.subdl.com") &&
                uri.port in listOf(-1, 443) && uri.path in listOf("", "/api", "/api/v1", "/api/v1/subtitles", "/api/v1/me")
        }

        private fun languageSearchBase(address: String): String? {
            val base = webBase(address) ?: return null
            if (isSubDL(base)) return SUBDL_API
            if (URI(base).path.isEmpty()) return "$base/api/v1"
            return base.removeSuffix("/subtitles").removeSuffix("/me")
        }

        /** What to call a source at [address] when the user doesn't name it: its host, without "www." or "api.". */
        fun nameFor(address: String): String {
            if (defaultDownloadAddress(address) != null) return "SubDL"
            val host = address.trim().substringAfter("://").substringBefore('/').substringBefore(':')
            return host.removePrefix("www.").removePrefix("api.").ifEmpty { address.trim() }
        }
    }
}

/** Where the subtitle sources are kept, with which show each was found as. */
interface SourceStore {
    val subtitleSources: List<SubtitleSource>

    /** Last manual picker choice, independent of automatic lookup order. */
    var lastSubtitleSourceId: String?

    fun updateSubtitleSources(sources: List<SubtitleSource>)

    /** The show [rememberShow] last kept under [key], or null. */
    fun rememberedShow(key: String): String?

    fun rememberShow(key: String, value: String)
}
