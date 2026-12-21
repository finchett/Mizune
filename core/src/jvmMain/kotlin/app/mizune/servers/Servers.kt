package app.mizune.servers

import org.json.JSONArray
import org.json.JSONObject

/** The kinds of media server Mizune knows about. */
enum class ServerKind { Jellyfin, Plex }

/**
 * A server someone has signed in to, as the apps keep it in their settings. The token isn't part
 * of it; the apps keep that somewhere safer.
 */
data class ServerAccount(
    /** Mizune's own id for the account, a random UUID made when it's added. */
    val id: String,
    val kind: ServerKind,
    /** The server's name. */
    val name: String,
    /** The server's own id (Jellyfin's `Id`, Plex's `machineIdentifier`). */
    val serverId: String,
    /** Base URLs, the most preferred first. */
    val addresses: List<String>,
    val userId: String,
    val userName: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.name)
        .put("name", name)
        .put("serverId", serverId)
        .put("addresses", JSONArray().also { array -> addresses.forEach { array.put(it) } })
        .put("userId", userId)
        .put("userName", userName)

    companion object {
        /** Reads what [toJson] wrote; throws `JSONException` or `IllegalArgumentException` for anything else. */
        fun fromJson(json: JSONObject): ServerAccount {
            val addresses = json.getJSONArray("addresses")
            return ServerAccount(
                id = json.getString("id"),
                kind = ServerKind.valueOf(json.getString("kind")),
                name = json.getString("name"),
                serverId = json.getString("serverId"),
                addresses = (0 until addresses.length()).map { addresses.getString(it) },
                userId = json.getString("userId"),
                userName = json.getString("userName"),
            )
        }
    }
}

/** What a server is told about this install of Mizune. */
data class ClientInfo(
    val version: String,
    val deviceName: String,
    /** Random and kept by the app, so the server lists this device once. */
    val deviceId: String,
    val appName: String = "Mizune",
)

/** Why a call to a media server failed. */
sealed class ServerException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The server couldn't be connected to, or didn't answer in time. */
class ServerUnreachable(message: String = "Couldn't reach the server", cause: Throwable? = null) :
    ServerException(message, cause)

/** The server refused the token or, when signing in, the user name and password. */
class ServerSignedOut(message: String = "The server has signed Mizune out") : ServerException(message)

/** Anything else that went wrong, in the server's words where it gives any. */
class ServerError(message: String, cause: Throwable? = null) : ServerException(message, cause)

enum class ServerStatus { Ok, Unreachable, SignedOut }

enum class ItemType { Folder, Show, Season, Episode, Film, Video }

/** A library, folder, show, season or video on a server. */
data class ServerItem(
    val id: String,
    val type: ItemType,
    val name: String,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val seasonName: String? = null,
    /** The episode's number within its season. */
    val episodeIndex: Int? = null,
    /** The season's number: of a season, or of the season an episode is in. */
    val seasonIndex: Int? = null,
    /** Length in seconds. */
    val runtime: Double? = null,
    /** Where the user stopped, in seconds, as the server has it. */
    val position: Double = 0.0,
    val played: Boolean = false,
    /** How many episodes a show has and how many of them are watched, where the server says. */
    val episodes: Int? = null,
    val watchedEpisodes: Int? = null,
    /** Changes when the item's picture does; null when it has no picture. */
    val imageTag: String? = null,
    val year: Int? = null,
    /**
     * What a show or film is called in databases, such as "tvdb" to "12345": those of [PROVIDERS]
     * that the server names.
     */
    val providerIds: Map<String, String> = emptyMap(),
    /** For a library that holds only shows or only films, which of the two. */
    val holds: ItemType? = null,
) {
    val hasImage: Boolean get() = imageTag != null

    companion object {
        /** The databases whose ids are read, from servers and from folder names. */
        val PROVIDERS = setOf("tvdb", "tmdb", "imdb")
    }
}

/** A subtitle track of a video on a server. */
data class RemoteSubtitle(
    /** The stream's index within the video. */
    val index: Int,
    /** The language code as the server gives it, such as "jpn". */
    val language: String?,
    val title: String?,
    val codec: String,
    /** A file beside the video, as opposed to a track inside it. */
    val external: Boolean,
    /** A picture track (PGS, VobSub or DVB), which has no text to fetch. */
    val picture: Boolean,
    val default: Boolean,
    /** The server's own path for the track, when it gives one. */
    val path: String? = null,
)

private val PICTURE_CODECS =
    setOf("pgs", "pgssub", "hdmv_pgs_subtitle", "vobsub", "dvdsub", "dvd_subtitle", "dvb", "dvbsub", "dvb_subtitle", "xsub")

/** Whether a server's name for a subtitle codec is that of a picture track. */
internal fun isPictureCodec(codec: String) = codec.lowercase().let { it in PICTURE_CODECS || it.startsWith("dvb_sub") }

/** A subtitle track's text, with a file name to hand to `SubtitleFiles.parseSidecar`. */
data class SubtitleText(val fileName: String, val text: String)

/** How to play a video. Not a data class, so that the token in [headers] can't end up in a log. */
class Playback(
    val itemId: String,
    /** The original file on the server. */
    val url: String,
    /** What a request for [url] has to carry. */
    val headers: Map<String, String>,
    val container: String?,
    /** Length in seconds. */
    val duration: Double?,
    val subtitles: List<RemoteSubtitle>,
    val mediaSourceId: String,
    val playSessionId: String?,
    /** Changes when the file on the server does, where the server says. */
    val version: String? = null,
    /** The preview indexes Plex says it has made of the file, such as "sd". */
    val previewIndexes: String? = null,
)

/** What per-video state is stored under for a server video. It doesn't change with the server's address. */
object ServerKeys {
    fun jellyfin(serverId: String, itemId: String) = "jellyfin:$serverId/$itemId"

    fun plex(machineIdentifier: String, ratingKey: String) = "plex:$machineIdentifier/$ratingKey"

    fun of(account: ServerAccount, itemId: String) = when (account.kind) {
        ServerKind.Jellyfin -> jellyfin(account.serverId, itemId)
        ServerKind.Plex -> plex(account.serverId, itemId)
    }
}
