package app.mizune.servers

import app.mizune.servers.JellyfinHttp.Companion.encode
import app.mizune.subs.SubtitleEncoding
import app.mizune.subs.SubtitleFiles
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** A Jellyfin server, 10.10 or later. */
class JellyfinServer(
    override val account: ServerAccount,
    private val token: String,
    client: ClientInfo,
) : MediaServer {
    private val http = JellyfinHttp(client)
    private val user get() = "userId=${encode(account.userId)}"

    /** The address that last answered, tried first. */
    @Volatile
    private var address = account.addresses.first()

    /** The addresses where `/System/Info/Public` has named this server. The token goes to no other. */
    private val confirmed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Asks each address who it is again, as the network may have changed since it last did. */
    override fun check(): ServerStatus {
        confirmed.clear()
        return try {
            get("/Users/Me")
            ServerStatus.Ok
        } catch (e: ServerSignedOut) {
            ServerStatus.SignedOut
        } catch (e: ServerException) {
            ServerStatus.Unreachable
        }
    }

    override fun libraries(): List<ServerItem> = get("/UserViews?$user").json().objects("Items")
        .filter { it.string("CollectionType") !in NOT_VIDEO }
        .map { view ->
            ServerItem(
                id = view.getString("Id"),
                type = ItemType.Folder,
                name = view.string("Name").orEmpty(),
                imageTag = view.optJSONObject("ImageTags")?.string("Primary"),
                holds = when (view.string("CollectionType")) {
                    "tvshows" -> ItemType.Show
                    "movies" -> ItemType.Film
                    else -> null
                },
            )
        }

    override fun children(parent: ServerItem): List<ServerItem> {
        val id = encode(parent.id)
        return when (parent.type) {
            ItemType.Show -> pages("/Shows/$id/Seasons?$user")
            ItemType.Season -> {
                val series = encode(parent.seriesId ?: item(parent.id).seriesId ?: throw ServerError("The season has no show"))
                pages("/Shows/$series/Episodes?seasonId=$id&$user")
            }
            else -> {
                // a library of shows or films is listed by what it holds, past any folders it's arranged in
                val kind = when (parent.holds) {
                    ItemType.Show -> "&recursive=true&includeItemTypes=Series"
                    ItemType.Film -> "&recursive=true&includeItemTypes=Movie"
                    else -> ""
                }
                pages("/Items?parentId=$id&$user&sortBy=SortName&fields=ProviderIds,RecursiveItemCount$kind")
            }
        }
    }

    override fun item(id: String): ServerItem =
        parseItem(get("/Items/${encode(id)}?$user").json()) ?: throw ServerError("That item isn't a video")

    override fun resume(): List<ServerItem> =
        get("/UserItems/Resume?$user&mediaTypes=Video&limit=50").json().objects("Items").mapNotNull(::parseItem)

    override fun nextUp(seriesId: String): ServerItem? =
        get("/Shows/NextUp?seriesId=${encode(seriesId)}&$user&limit=1").json().objects("Items")
            .firstNotNullOfOrNull(::parseItem)

    override fun playback(itemId: String): Playback {
        val path = "/Items/${encode(itemId)}/PlaybackInfo?$user"
        val (base, response) = send("POST", path, JSONObject().put("UserId", account.userId))
        val info = response.json()
        val source = info.objects("MediaSources").firstOrNull()
            ?: throw ServerError(info.string("ErrorCode")?.let { "The server can't play this video ($it)" }
                ?: "The server can't play this video")
        val sourceId = source.string("Id") ?: itemId
        return Playback(
            itemId = itemId,
            url = "$base/Videos/${encode(itemId)}/stream?static=true&mediaSourceId=${encode(sourceId)}",
            headers = mapOf("Authorization" to http.authorization(token)),
            container = source.string("Container"),
            duration = seconds(source, "RunTimeTicks"),
            subtitles = source.objects("MediaStreams").filter { it.string("Type") == "Subtitle" }.map(::parseSubtitle),
            mediaSourceId = sourceId,
            playSessionId = info.string("PlaySessionId"),
            version = source.string("ETag"),
        )
    }

    override fun subtitleText(playback: Playback, track: RemoteSubtitle): SubtitleText? {
        if (track.picture) return null
        val given = track.path?.let(::withoutKey)
        val givenFormat = given?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase()
        val format: String
        val path: String
        if (given != null && givenFormat in TEXT_FORMATS) {
            format = givenFormat!!
            path = given
        } else {
            format = if (track.codec.lowercase() in setOf("ass", "ssa")) "ass" else "srt"
            path = "/Videos/${encode(playback.itemId)}/${encode(playback.mediaSourceId)}" +
                "/Subtitles/${track.index}/0/Stream.$format"
        }
        // the first request for a track inside a video makes the server read the whole file
        val bytes = get(path, readTimeout = 180_000).body
        // a dot in the title would be read as the start of a language tag
        val title = track.title?.replace('.', ' ')?.replace('/', ' ')?.ifBlank { null } ?: "Track ${track.index}"
        val language = track.language?.let { ".$it" }.orEmpty()
        val name = "$title$language.$format"
        val text = SubtitleEncoding.decode(bytes, name, listOfNotNull(SubtitleFiles.codeForTag(track.language)))
        return SubtitleText(name, text)
    }

    /** From the item's `Trickplay`, which lists by media source the widths it has sheets of. */
    override fun previews(playback: Playback, width: Int): ServerPreviews? {
        val item = get("/Items/${encode(playback.itemId)}?$user&fields=Trickplay").json()
        val sources = item.optJSONObject("Trickplay") ?: return null
        // Android's JSONObject has keys() but not keySet()
        val widths = sources.keys().asSequence().firstOrNull { it.equals(playback.mediaSourceId, ignoreCase = true) }
            ?.let(sources::optJSONObject) ?: return null
        val info = widths.keys().asSequence().mapNotNull(widths::optJSONObject)
            .filter { info -> TRICKPLAY_NUMBERS.all { info.optInt(it) > 0 } }
            .minByOrNull { abs(it.optInt("Width") - width) } ?: return null
        val sheetWidth = info.optInt("Width")
        return TrickplayPreviews(
            width = sheetWidth,
            height = info.optInt("Height"),
            columns = info.optInt("TileWidth"),
            rows = info.optInt("TileHeight"),
            count = info.optInt("ThumbnailCount"),
            interval = info.optLong("Interval"),
        ) { index ->
            val path = "/Videos/${encode(playback.itemId)}/Trickplay/$sheetWidth/$index.jpg" +
                "?mediaSourceId=${encode(playback.mediaSourceId)}"
            val response = exchange("GET", path, limit = MAX_PREVIEW_IMAGE).second
            when {
                response.status == 404 || response.tooBig -> null
                response.ok -> response.body
                else -> throw failure(response)
            }
        }
    }

    override fun image(itemId: String, maxWidth: Int): ByteArray? {
        val (_, response) = exchange("GET", "/Items/${encode(itemId)}/Images/Primary?maxWidth=$maxWidth")
        return when {
            response.status == 404 -> null
            response.ok -> response.body
            else -> throw failure(response)
        }
    }

    override fun reportStart(playback: Playback, positionSeconds: Double) {
        send("POST", "/Sessions/Playing", report(playback, positionSeconds).put("IsPaused", false))
    }

    override fun reportProgress(playback: Playback, positionSeconds: Double, paused: Boolean) {
        send("POST", "/Sessions/Playing/Progress", report(playback, positionSeconds).put("IsPaused", paused))
    }

    override fun reportStopped(playback: Playback, positionSeconds: Double) {
        send("POST", "/Sessions/Playing/Stopped", report(playback, positionSeconds))
    }

    override fun setPlayed(itemId: String, played: Boolean) {
        send(if (played) "POST" else "DELETE", "/UserPlayedItems/${encode(itemId)}?$user")
    }

    override fun signOut() {
        try {
            send("POST", "/Sessions/Logout")
        } catch (_: ServerSignedOut) {
            // the token is already gone
        }
    }

    private fun report(playback: Playback, positionSeconds: Double) = JSONObject()
        .put("ItemId", playback.itemId)
        .put("MediaSourceId", playback.mediaSourceId)
        .put("PlaySessionId", playback.playSessionId)
        .put("PositionTicks", (positionSeconds.coerceAtLeast(0.0) * TICKS_PER_SECOND).toLong())
        .put("PlayMethod", "DirectPlay")
        .put("CanSeek", true)

    /** Every page of a list. */
    private fun pages(path: String): List<ServerItem> {
        val items = mutableListOf<ServerItem>()
        var start = 0
        while (true) {
            val page = get("$path&startIndex=$start&limit=$PAGE").json()
            val raw = page.optJSONArray("Items") ?: JSONArray()
            items += page.objects("Items").mapNotNull(::parseItem)
            start += raw.length()
            val total = page.int("TotalRecordCount")
            val more = if (total != null) start < total else raw.length() == PAGE
            if (raw.length() == 0 || !more) return items
        }
    }

    private fun get(path: String, readTimeout: Int = 20_000): JellyfinHttp.Response =
        send("GET", path, readTimeout = readTimeout).second

    /** As [exchange], but anything other than success throws. */
    private fun send(
        method: String,
        path: String,
        body: JSONObject? = null,
        readTimeout: Int = 20_000,
    ): Pair<String, JellyfinHttp.Response> {
        val result = exchange(method, path, body, readTimeout)
        if (!result.second.ok) throw failure(result.second)
        return result
    }

    /**
     * Whether this server, and not some other machine that has the same local address on another
     * network, is at [base]. It asks `/System/Info/Public`, which needs no token.
     */
    private fun confirm(base: String): Boolean {
        val info = http.request(base, "GET", "/System/Info/Public")
        val id = if (info.ok) runCatching { info.json().string("Id") }.getOrNull() else null
        val same = id == account.serverId
        if (same) confirmed.add(base) else confirmed.remove(base)
        return same
    }

    /**
     * Sends the request to the first of the account's addresses that answers as this server, and
     * says which that was. An address that stops answering has to be confirmed again, as the
     * network may have changed.
     */
    private fun exchange(
        method: String,
        path: String,
        body: JSONObject? = null,
        readTimeout: Int = 20_000,
        limit: Int = Int.MAX_VALUE,
    ): Pair<String, JellyfinHttp.Response> {
        val first = address
        var failure: ServerUnreachable? = null
        for (base in listOf(first) + account.addresses.filter { it != first }) {
            try {
                if (base !in confirmed && !confirm(base)) continue
                val response = http.request(base, method, path, token, body, readTimeout, limit)
                address = base
                return base to response
            } catch (e: ServerUnreachable) {
                confirmed.remove(base)
                failure = e
            }
        }
        throw failure ?: ServerUnreachable()
    }

    private fun failure(response: JellyfinHttp.Response): ServerException =
        if (response.status == 401 || response.status == 403) ServerSignedOut() else response.error()

    private fun parseItem(json: JSONObject): ServerItem? {
        val type = when (json.string("Type")) {
            "Series" -> ItemType.Show
            "Season" -> ItemType.Season
            "Episode" -> ItemType.Episode
            "Movie" -> ItemType.Film
            "Video", "MusicVideo" -> ItemType.Video
            "Folder", "CollectionFolder", "UserView", "AggregateFolder" -> ItemType.Folder
            // music, photos, books, collections and playlists
            else -> return null
        }
        // an episode the server knows of but has no file for
        if (type == ItemType.Episode && json.string("LocationType") == "Virtual") return null
        val data = json.optJSONObject("UserData")
        val number = json.int("IndexNumber")
        // a show's episodes, and those of them not yet watched
        val episodes = json.int("RecursiveItemCount").takeIf { type == ItemType.Show }
        val unplayed = data?.int("UnplayedItemCount")
        return try {
            ServerItem(
                id = json.getString("Id"),
                type = type,
                name = json.string("Name").orEmpty(),
                seriesId = json.string("SeriesId"),
                seriesName = json.string("SeriesName"),
                seasonId = json.string("SeasonId"),
                seasonName = json.string("SeasonName"),
                episodeIndex = number.takeIf { type == ItemType.Episode },
                seasonIndex = if (type == ItemType.Season) number else json.int("ParentIndexNumber").takeIf { type == ItemType.Episode },
                runtime = seconds(json, "RunTimeTicks"),
                position = data?.let { seconds(it, "PlaybackPositionTicks") } ?: 0.0,
                played = data?.optBoolean("Played") ?: false,
                episodes = episodes.takeIf { unplayed != null },
                watchedEpisodes = if (episodes != null && unplayed != null) (episodes - unplayed).coerceAtLeast(0) else null,
                imageTag = json.optJSONObject("ImageTags")?.string("Primary"),
                year = json.int("ProductionYear"),
                providerIds = providerIds(json),
            )
        } catch (e: JSONException) {
            throw ServerError("The server listed an item without an id", e)
        }
    }

    private fun providerIds(json: JSONObject): Map<String, String> {
        val ids = json.optJSONObject("ProviderIds") ?: return emptyMap()
        return ids.keys().asSequence().mapNotNull { name ->
            val provider = name.lowercase().takeIf { it in ServerItem.PROVIDERS } ?: return@mapNotNull null
            ids.string(name)?.takeIf { it.isNotBlank() }?.let { provider to it }
        }.toMap()
    }

    private fun parseSubtitle(stream: JSONObject): RemoteSubtitle {
        val codec = stream.string("Codec").orEmpty()
        val picture = if (stream.has("IsTextSubtitleStream")) {
            !stream.optBoolean("IsTextSubtitleStream")
        } else {
            isPictureCodec(codec)
        }
        return RemoteSubtitle(
            index = stream.optInt("Index"),
            language = stream.string("Language"),
            title = stream.string("Title"),
            codec = codec,
            external = stream.optBoolean("IsExternal"),
            picture = picture,
            default = stream.optBoolean("IsDefault"),
            // only the server's own paths: the token mustn't be sent anywhere else
            path = stream.string("DeliveryUrl")?.takeIf { it.startsWith("/") && !it.startsWith("//") },
        )
    }

    /** Drops a token in the query, which newer servers refuse; the header carries it. */
    private fun withoutKey(path: String): String {
        val query = path.substringAfter('?', "").split('&')
            .filter { it.isNotEmpty() && it.substringBefore('=').lowercase() !in setOf("api_key", "apikey") }
        return path.substringBefore('?') + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
    }

    private fun seconds(json: JSONObject, key: String): Double? =
        if (json.isNull(key)) null else json.optLong(key) / TICKS_PER_SECOND

    private companion object {
        /** Jellyfin counts time in ticks of 100 ns. */
        const val TICKS_PER_SECOND = 10_000_000.0
        const val PAGE = 200
        val TRICKPLAY_NUMBERS = listOf("Width", "Height", "TileWidth", "TileHeight", "ThumbnailCount", "Interval")
        val NOT_VIDEO = setOf("music", "books", "photos", "livetv", "playlists", "boxsets", "trailers")
        val TEXT_FORMATS = setOf("srt", "ass", "ssa", "vtt")
    }
}
