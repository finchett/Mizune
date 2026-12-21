package app.mizune.servers

import app.mizune.servers.JellyfinHttp.Companion.encode
import org.json.JSONObject
import java.net.URL
import java.util.UUID

/** What a server says about itself before anyone signs in. */
data class ServerInfo(
    /** The address as it should be used from here on. */
    val address: String,
    val id: String,
    val name: String,
    val version: String,
)

/** A new sign-in. Not a data class, so that the token can't end up in a log. */
class SignedIn(val token: String, val account: ServerAccount)

/** A Quick Connect request: the user types [code] into Jellyfin, and [secret] is what's asked about. */
class QuickConnect(val code: String, val secret: String)

/**
 * Signing in to a Jellyfin server, by password or Quick Connect. Every call blocks and throws
 * [ServerException]. The Quick Connect calls take the address [publicInfo] answered with.
 */
class JellyfinSignIn(client: ClientInfo) {
    private val http = JellyfinHttp(client)

    /** Also how an address someone typed is checked, following a redirect such as http to https. */
    fun publicInfo(address: String): ServerInfo {
        var base = normalise(address)
        var redirects = 0
        while (true) {
            val response = http.request(base, "GET", INFO)
            val location = response.location
            if (response.status in 300..399 && location != null && redirects++ < 3) {
                val target = URL(URL(base + INFO), location).toString()
                if (target.endsWith(INFO, ignoreCase = true)) {
                    base = target.dropLast(INFO.length)
                    continue
                }
            }
            if (!response.ok) throw response.error()
            val info = response.json()
            val id = info.string("Id") ?: throw ServerError("That address isn't a Jellyfin server")
            return ServerInfo(base, id, info.string("ServerName") ?: "Jellyfin", info.string("Version").orEmpty())
        }
    }

    /** Throws [ServerSignedOut] when the server refuses the name or password. */
    fun signIn(address: String, user: String, password: String): SignedIn {
        val info = publicInfo(address)
        val body = JSONObject().put("Username", user).put("Pw", password)
        val response = http.request(info.address, "POST", "/Users/AuthenticateByName", body = body)
        if (response.status == 401) throw ServerSignedOut("Wrong user name or password")
        if (!response.ok) throw response.error()
        return signedIn(info, response.json())
    }

    fun quickConnectEnabled(address: String): Boolean {
        val response = http.request(normalise(address), "GET", "/QuickConnect/Enabled")
        if (!response.ok) throw response.error()
        return response.text().trim() == "true"
    }

    fun quickConnectStart(address: String): QuickConnect {
        val response = http.request(normalise(address), "POST", "/QuickConnect/Initiate")
        if (response.status == 401) throw ServerError("Quick Connect is turned off on this server")
        if (!response.ok) throw response.error()
        val json = response.json()
        val code = json.string("Code")
        val secret = json.string("Secret")
        if (code == null || secret == null) throw ServerError("The server didn't give a Quick Connect code")
        return QuickConnect(code, secret)
    }

    /** True once the user has entered the code. A request that has expired throws [ServerError]. */
    fun quickConnectPoll(address: String, secret: String): Boolean {
        val response = http.request(normalise(address), "GET", "/QuickConnect/Connect?secret=${encode(secret)}")
        if (!response.ok) throw response.error()
        return response.json().optBoolean("Authenticated")
    }

    fun quickConnectFinish(address: String, secret: String): SignedIn {
        val info = publicInfo(address)
        val body = JSONObject().put("Secret", secret)
        val response = http.request(info.address, "POST", "/Users/AuthenticateWithQuickConnect", body = body)
        if (response.status == 401) throw ServerSignedOut("The server didn't accept the Quick Connect code")
        if (!response.ok) throw response.error()
        return signedIn(info, response.json())
    }

    private fun signedIn(info: ServerInfo, json: JSONObject): SignedIn {
        val token = json.string("AccessToken")
        val user = json.optJSONObject("User")
        val userId = user?.string("Id")
        if (token == null || userId == null) throw ServerError("The server's answer to signing in was incomplete")
        val account = ServerAccount(
            id = UUID.randomUUID().toString(),
            kind = ServerKind.Jellyfin,
            name = info.name,
            serverId = info.id,
            addresses = listOf(info.address),
            userId = userId,
            userName = user.string("Name").orEmpty(),
        )
        return SignedIn(token, account)
    }

    companion object {
        private const val INFO = "/System/Info/Public"

        /**
         * A base URL from what someone typed or pasted: `http://` when there's no scheme, and
         * without the web app's own path or a trailing slash.
         */
        fun normalise(address: String): String {
            var url = address.trim().substringBefore('#').substringBefore('?')
            if ("://" !in url) url = "http://$url"
            url = url.trimEnd('/')
            if (url.endsWith("/index.html", ignoreCase = true)) url = url.dropLast("/index.html".length)
            if (url.endsWith("/web", ignoreCase = true)) url = url.dropLast("/web".length)
            return url.trimEnd('/')
        }
    }
}
