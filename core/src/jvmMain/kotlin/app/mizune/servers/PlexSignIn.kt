package app.mizune.servers

import app.mizune.servers.JellyfinHttp.Companion.encode
import org.json.JSONObject
import java.util.UUID

/** A sign-in waiting for the user to approve it in the browser. */
data class PlexPin(val id: String, val code: String)

/** The Plex account a token belongs to. */
data class PlexUser(val id: String, val name: String)

/** One way of reaching a server. */
data class PlexConnection(val uri: String, val local: Boolean, val relay: Boolean, val protocol: String)

/** A server the Plex account can use. Not a data class, so that the token can't end up in a log. */
class PlexResource(
    val name: String,
    /** The server's `machineIdentifier`. */
    val machineIdentifier: String,
    /** The token for this server, which is the one to keep for its account. */
    val accessToken: String,
    /** The user's own server, as opposed to one shared with them. */
    val owned: Boolean,
    val connections: List<PlexConnection>,
)

/**
 * Signing in through plex.tv: [start], open [authUrl] in the browser, [poll] about once a second,
 * then pick one of [servers]. Every call but [authUrl] and [account] blocks and throws
 * [ServerException].
 */
class PlexSignIn(private val client: ClientInfo, private val plexTv: String = "https://plex.tv") {
    private val http = PlexHttp(client)

    fun start(): PlexPin {
        val json = send("POST", "/api/v2/pins?strong=true").json()
        val id = json.string("id")
        val code = json.string("code")
        if (id == null || code == null) throw ServerError("Plex didn't give a sign-in code")
        return PlexPin(id, code)
    }

    /** The page on which the user approves [pin]. */
    fun authUrl(pin: PlexPin): String =
        "https://app.plex.tv/auth#?clientID=${encode(client.deviceId)}&code=${encode(pin.code)}" +
            "&context%5Bdevice%5D%5Bproduct%5D=${encode(client.appName)}"

    /** The account's token once the user has approved [pin], until then null. */
    fun poll(pin: PlexPin): String? {
        val response = http.request(plexTv, "GET", "/api/v2/pins/${encode(pin.id)}")
        if (response.status == 404) throw ServerError(EXPIRED)
        if (!response.ok) throw response.error()
        val json = response.json()
        json.string("authToken")?.let { return it }
        if (json.int("expiresIn")?.let { it <= 0 } == true) throw ServerError(EXPIRED)
        return null
    }

    fun user(token: String): PlexUser {
        val json = send("GET", "/api/v2/user", token).json()
        val id = json.string("id") ?: throw ServerError("Plex didn't say whose account this is")
        return PlexUser(id, json.string("username") ?: json.string("title").orEmpty())
    }

    /** The account's servers that have at least one address. */
    fun servers(token: String): List<PlexResource> {
        val array = send("GET", "/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1", token).array()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull(::parseResource)
    }

    /** The account to keep for [resource]; its token is [PlexResource.accessToken]. */
    fun account(resource: PlexResource, user: PlexUser): ServerAccount = ServerAccount(
        id = UUID.randomUUID().toString(),
        kind = ServerKind.Plex,
        name = resource.name,
        serverId = resource.machineIdentifier,
        // local, then remote, then relayed; https before http within each
        addresses = resource.connections
            .sortedWith(compareBy({ it.relay }, { !it.local }, { it.protocol != "https" }))
            .map { it.uri }
            .distinct(),
        userId = user.id,
        userName = user.name,
    )

    private fun send(method: String, path: String, token: String? = null): PlexHttp.Response {
        val response = http.request(plexTv, method, path, token)
        if (response.status == 401) throw ServerSignedOut()
        if (!response.ok) throw response.error()
        return response
    }

    private fun parseResource(json: JSONObject): PlexResource? {
        if ("server" !in json.string("provides").orEmpty().split(',')) return null
        val connections = json.objects("connections").mapNotNull { connection ->
            val uri = connection.string("uri")?.trimEnd('/') ?: return@mapNotNull null
            PlexConnection(
                uri = uri,
                local = connection.optBoolean("local"),
                relay = connection.optBoolean("relay"),
                protocol = connection.string("protocol") ?: uri.substringBefore("://"),
            )
        }
        if (connections.isEmpty()) return null
        return PlexResource(
            name = json.string("name") ?: "Plex",
            machineIdentifier = json.string("clientIdentifier") ?: return null,
            accessToken = json.string("accessToken") ?: return null,
            owned = json.optBoolean("owned"),
            connections = connections,
        )
    }

    private companion object {
        const val EXPIRED = "The Plex sign-in has expired. Start it again."
    }
}
