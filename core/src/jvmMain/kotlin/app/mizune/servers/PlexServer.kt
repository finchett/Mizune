package app.mizune.servers

import app.mizune.servers.JellyfinHttp.Companion.encode
import app.mizune.subs.SubtitleEncoding
import app.mizune.subs.SubtitleFiles
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * A Plex Media Server. [token] is the server's own (see [PlexResource.accessToken]) and only ever
 * travels in a header.
 */
class PlexServer(
    override val account: ServerAccount,
    private val token: String,
    client: ClientInfo,
) : MediaServer {
    private val http = PlexHttp(client)

    /** The address that last answered, tried first. */
    @Volatile
    private var address = account.addresses.first()

    private val addresses: List<String>
        get() = address.let { first -> listOf(first) + account.addresses.filter { it != first } }

    /** The addresses where `/identity` has named this server. The token goes to no other. */
    private val confirmed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Looks for an address where this server answers, asking each who it is again. */
    override fun check(): ServerStatus {
        confirmed.clear()
        for (base in addresses) {
            try {
                if (!confirm(base)) continue
                address = base
                send("/library/sections")
                return ServerStatus.Ok
            } catch (e: ServerSignedOut) {
                return ServerStatus.SignedOut
            } catch (_: ServerException) {
                // try the next address
            }
        }
        return ServerStatus.Unreachable
    }

    override fun libraries(): List<ServerItem> = get("/library/sections").objects("Directory").mapNotNull { section ->
        val holds = when (section.string("type")) {
            "show" -> ItemType.Show
            "movie" -> ItemType.Film
            else -> return@mapNotNull null
        }
        ServerItem(
            id = section.string("key") ?: return@mapNotNull null,
            type = ItemType.Folder,
            name = section.string("title").orEmpty(),
            holds = holds,
        )
    }

    /** A [ItemType.Folder] is taken to be a library, as Plex has no other folders here. */
    override fun children(parent: ServerItem): List<ServerItem> = pages(
        if (parent.type == ItemType.Folder) {
            "/library/sections/${encode(parent.id)}/all?includeGuids=1"
        } else {
            "/library/metadata/${encode(parent.id)}/children"
        },
    )

    override fun item(id: String): ServerItem =
        parseItem(metadata(id)) ?: throw ServerError("That item isn't a video")

    /**
     * From `/hubs/continueWatching`, or `/library/onDeck` on a server that answers that with 404.
     * Which of the two Plex's reference intends for apps is unconfirmed.
     */
    override fun resume(): List<ServerItem> {
        val limit = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to "50")
        var response = exchange("/hubs/continueWatching", limit).second
        if (response.status == 404) response = exchange("/library/onDeck", limit).second
        if (!response.ok) throw failure(response)
        val container = response.container()
        // a hub holds its items one level further in
        val items = container.objects("Hub").flatMap { it.objects("Metadata") } + container.objects("Metadata")
        return items.mapNotNull(::parseItem).filter { it.type == ItemType.Episode || it.type == ItemType.Film }
    }

    /** Uses `includeOnDeck`, which comes from python-plexapi and is unconfirmed. */
    override fun nextUp(seriesId: String): ServerItem? {
        val show = get("/library/metadata/${encode(seriesId)}?includeOnDeck=1")
            .objects("Metadata").firstOrNull() ?: return null
        val onDeck = show.optJSONObject("OnDeck") ?: return null
        val episode = onDeck.optJSONObject("Metadata") ?: onDeck.objects("Metadata").firstOrNull()
        return episode?.let(::parseItem)
    }

    /** The first version of the item and its first file. */
    override fun playback(itemId: String): Playback {
        val (base, response) = send("/library/metadata/${encode(itemId)}")
        val item = response.container().objects("Metadata").firstOrNull()
        val media = item?.objects("Media")?.firstOrNull()
        val part = media?.objects("Part")?.firstOrNull()
        val key = part?.string("key")?.let(::ownPath)
        if (item == null || media == null || part == null || key == null) {
            throw ServerError("The server can't play this video")
        }
        val streams = part.objects("Stream").filter { it.int("streamType") == SUBTITLE_STREAM }
        // sidecar files have no index, so they're numbered after the streams that do
        var spare = part.objects("Stream").mapNotNull { it.int("index") }.fold(-1, ::maxOf)
        return Playback(
            itemId = itemId,
            url = base + key,
            headers = http.headers(token),
            container = part.string("container") ?: media.string("container"),
            duration = seconds(part, "duration") ?: seconds(media, "duration") ?: seconds(item, "duration"),
            subtitles = streams.map { parseSubtitle(it, it.int("index") ?: ++spare) },
            mediaSourceId = part.string("id") ?: itemId,
            playSessionId = null,
            // the key has the time the file last changed in it
            version = key,
            previewIndexes = part.string("indexes"),
        )
    }

    override val givesEmbeddedText: Boolean get() = false

    /**
     * Only external text tracks, which the server serves as files. Null for picture tracks and for
     * tracks inside the video, which Plex doesn't serve; those are read from the file itself.
     */
    override fun subtitleText(playback: Playback, track: RemoteSubtitle): SubtitleText? {
        val path = track.path
        if (track.picture || !track.external || path == null) return null
        val format = when (track.codec.lowercase()) {
            "ass", "ssa" -> "ass"
            "vtt", "webvtt" -> "vtt"
            "ttml" -> "ttml"
            else -> "srt"
        }
        val bytes = send(path).second.body
        // a dot in the title would be read as the start of a language tag
        val title = track.title?.replace('.', ' ')?.replace('/', ' ')?.ifBlank { null } ?: "Track ${track.index}"
        val language = track.language?.let { ".$it" }.orEmpty()
        val name = "$title$language.$format"
        val text = SubtitleEncoding.decode(bytes, name, listOfNotNull(SubtitleFiles.codeForTag(track.language)))
        return SubtitleText(name, text)
    }

    /**
     * The part's `sd` index, which the server has only if it's set to make video preview
     * thumbnails. It's fetched whole if it's no more than [MAX_PREVIEW_INDEX] bytes, and otherwise,
     * or if it can't be read, a picture at a time.
     */
    override fun previews(playback: Playback, width: Int): ServerPreviews? {
        if ("sd" !in playback.previewIndexes.orEmpty().split(',')) return null
        val index = "/library/parts/${encode(playback.mediaSourceId)}/indexes/sd"
        val response = exchange(index, limit = MAX_PREVIEW_INDEX).second
        if (response.status == 404) return null
        if (!response.ok) throw failure(response)
        val whole = if (response.tooBig) null else BifPreviews.parse(response.body)
        return whole ?: SinglePreviews { time ->
            val picture = exchange("$index/$time", limit = MAX_PREVIEW_IMAGE).second
            when {
                picture.status == 404 || picture.tooBig -> null
                picture.ok -> picture.body
                else -> throw failure(picture)
            }
        }
    }

    /** Scaled by the server, or the picture as it is if the server can't scale it. */
    override fun image(itemId: String, maxWidth: Int): ByteArray? {
        val metadata = exchange("/library/metadata/${encode(itemId)}").second
        if (metadata.status == 404) return null
        if (!metadata.ok) throw failure(metadata)
        val item = metadata.container().objects("Metadata").firstOrNull() ?: return null
        val thumb = item.string("thumb")?.let(::withoutToken) ?: return null
        // episode pictures are stills, the others posters
        val height = if (item.string("type") == "episode") maxWidth * 9 / 16 else maxWidth * 3 / 2
        var response = exchange(
            "/photo/:/transcode?url=${encode(thumb)}&width=$maxWidth&height=$height&minSize=1&upscale=1",
        ).second
        val direct = ownPath(thumb)
        if (!response.ok && response.status != 401 && direct != null) response = exchange(direct).second
        return when {
            response.status == 404 -> null
            response.ok -> response.body
            else -> throw failure(response)
        }
    }

    /** The `/:/timeline` call and its parameters come from python-plexapi and are unconfirmed. */
    override fun reportStart(playback: Playback, positionSeconds: Double) {
        timeline(playback, positionSeconds, "playing")
    }

    /** As [reportStart], unconfirmed. */
    override fun reportProgress(playback: Playback, positionSeconds: Double, paused: Boolean) {
        timeline(playback, positionSeconds, if (paused) "paused" else "playing")
    }

    /** As [reportStart], unconfirmed. */
    override fun reportStopped(playback: Playback, positionSeconds: Double) {
        timeline(playback, positionSeconds, "stopped")
    }

    /** `/:/scrobble` and `/:/unscrobble` come from python-plexapi and are unconfirmed. */
    override fun setPlayed(itemId: String, played: Boolean) {
        val action = if (played) "scrobble" else "unscrobble"
        send("/:/$action?key=${encode(itemId)}&identifier=$LIBRARY")
    }

    // Plex has no per-device logout for a server token; the app deletes the token
    override fun signOut() = Unit

    private fun timeline(playback: Playback, positionSeconds: Double, state: String) {
        val id = encode(playback.itemId)
        val time = (positionSeconds.coerceAtLeast(0.0) * 1000).toLong()
        val duration = playback.duration?.let { "&duration=${(it * 1000).toLong()}" }.orEmpty()
        send(
            "/:/timeline?ratingKey=$id&key=${encode("/library/metadata/${playback.itemId}")}" +
                "&state=$state&time=$time$duration&identifier=$LIBRARY",
        )
    }

    private fun metadata(id: String): JSONObject =
        get("/library/metadata/${encode(id)}").objects("Metadata").firstOrNull()
            ?: throw ServerError("The server doesn't have that item")

    /** Every page of a list. */
    private fun pages(path: String): List<ServerItem> {
        val items = mutableListOf<ServerItem>()
        val seen = mutableSetOf<String>()
        var start = 0
        while (true) {
            val headers = mapOf("X-Plex-Container-Start" to "$start", "X-Plex-Container-Size" to "$PAGE")
            val container = send(path, headers).second.container()
            val raw = container.objects("Metadata")
            // entries such as "All episodes" have no rating key; one seen before means paging was ignored
            val fresh = raw.filter { entry -> entry.string("ratingKey")?.let(seen::add) == true }
            items += fresh.mapNotNull(::parseItem)
            start += raw.size
            val total = container.int("totalSize")
            val more = if (total != null) start < total else raw.size == PAGE
            if (fresh.isEmpty() || !more) return items
        }
    }

    private fun get(path: String): JSONObject = send(path).second.container()

    /** As [exchange], but anything other than success throws. */
    private fun send(path: String, headers: Map<String, String> = emptyMap()): Pair<String, PlexHttp.Response> {
        val result = exchange(path, headers)
        if (!result.second.ok) throw failure(result.second)
        return result
    }

    /**
     * Whether this server, and not some other machine that has the same local address on another
     * network, is at [base]. It asks `/identity`, which needs no token.
     */
    private fun confirm(base: String): Boolean {
        val identity = http.request(base, "GET", "/identity")
        val machine = if (identity.ok) {
            runCatching { identity.container().string("machineIdentifier") }.getOrNull()
        } else {
            null
        }
        val same = machine == account.serverId
        if (same) confirmed.add(base) else confirmed.remove(base)
        return same
    }

    /**
     * Sends the request to the first of the account's addresses that answers as this server, and
     * says which that was. An address that stops answering has to be confirmed again, as the
     * network may have changed. Everything a server is asked here is a GET.
     */
    private fun exchange(
        path: String,
        headers: Map<String, String> = emptyMap(),
        limit: Int = Int.MAX_VALUE,
    ): Pair<String, PlexHttp.Response> {
        var failure: ServerUnreachable? = null
        for (base in addresses) {
            try {
                if (base !in confirmed && !confirm(base)) continue
                val response = http.request(base, "GET", path, token, headers, limit)
                address = base
                return base to response
            } catch (e: ServerUnreachable) {
                confirmed.remove(base)
                failure = e
            }
        }
        throw failure ?: ServerUnreachable()
    }

    /** Only 401 is about the token; other refusals, such as of remote playback, carry their own message. */
    private fun failure(response: PlexHttp.Response): ServerException =
        if (response.status == 401) ServerSignedOut() else response.error()

    private fun parseItem(json: JSONObject): ServerItem? {
        val type = when (json.string("type")) {
            "show" -> ItemType.Show
            "season" -> ItemType.Season
            "episode" -> ItemType.Episode
            "movie" -> ItemType.Film
            "clip" -> ItemType.Video
            else -> return null
        }
        val id = json.string("ratingKey") ?: return null
        val episode = type == ItemType.Episode
        val season = type == ItemType.Season
        // a show's or season's viewCount counts plays of any episode, so go by the episodes watched
        val leaves = json.int("leafCount").takeIf { type == ItemType.Show || season }
        return ServerItem(
            id = id,
            type = type,
            name = json.string("title").orEmpty(),
            seriesId = if (episode) json.string("grandparentRatingKey") else json.string("parentRatingKey").takeIf { season },
            seriesName = if (episode) json.string("grandparentTitle") else json.string("parentTitle").takeIf { season },
            seasonId = json.string("parentRatingKey").takeIf { episode },
            seasonName = json.string("parentTitle").takeIf { episode },
            episodeIndex = json.int("index").takeIf { episode },
            seasonIndex = if (season) json.int("index") else json.int("parentIndex").takeIf { episode },
            runtime = seconds(json, "duration"),
            position = seconds(json, "viewOffset") ?: 0.0,
            played = if (leaves != null) {
                leaves > 0 && (json.int("viewedLeafCount") ?: 0) >= leaves
            } else {
                (json.int("viewCount") ?: 0) > 0
            },
            episodes = if (type == ItemType.Show) leaves else null,
            watchedEpisodes = if (type == ItemType.Show && leaves != null) json.int("viewedLeafCount") ?: 0 else null,
            imageTag = json.string("thumb")?.let(::withoutToken),
            year = json.int("year"),
            providerIds = providerIds(json),
        )
    }

    /** From the `Guid` entries, such as `tvdb://12345`; the older `guid` string isn't one of them. */
    private fun providerIds(json: JSONObject): Map<String, String> = json.objects("Guid").mapNotNull { guid ->
        val id = guid.string("id") ?: return@mapNotNull null
        val provider = id.substringBefore("://", "").takeIf { it in ServerItem.PROVIDERS } ?: return@mapNotNull null
        id.substringAfter("://").substringBefore('?').takeIf { it.isNotBlank() }?.let { provider to it }
    }.toMap()

    private fun parseSubtitle(stream: JSONObject, index: Int): RemoteSubtitle {
        val codec = stream.string("codec") ?: stream.string("format").orEmpty()
        val key = stream.string("key")
        return RemoteSubtitle(
            index = index,
            language = stream.string("languageCode") ?: stream.string("language"),
            title = stream.string("title") ?: stream.string("displayTitle"),
            codec = codec,
            external = key != null,
            picture = isPictureCodec(codec),
            default = stream.optBoolean("default"),
            path = key?.let(::ownPath),
        )
    }

    /** [path] if it's on this server, without any token in its query; the token mustn't go elsewhere. */
    private fun ownPath(path: String): String? =
        withoutToken(path).takeIf { it.startsWith("/") && !it.startsWith("//") }

    private fun withoutToken(path: String): String {
        val query = path.substringAfter('?', "").split('&')
            .filter { it.isNotEmpty() && !it.substringBefore('=').equals("X-Plex-Token", ignoreCase = true) }
        return path.substringBefore('?') + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
    }

    private fun seconds(json: JSONObject, key: String): Double? =
        if (json.isNull(key)) null else json.optLong(key) / 1000.0

    private companion object {
        const val PAGE = 200
        const val SUBTITLE_STREAM = 3
        const val LIBRARY = "com.plexapp.plugins.library"
    }
}
