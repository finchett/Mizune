package app.mizune.desktop

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Answers each request on a loopback port with what [answer] gives: a status and a body. */
internal open class FakeServer {
    val requests = CopyOnWriteArrayList<String>()
    var answer: (path: String, body: String) -> Pair<Int, String> = { _, _ -> 404 to "" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            requests += "${exchange.requestMethod} $path"
            val (status, text) = answer(path, body)
            val bytes = text.toByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
            exchange.close()
        }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"
    fun stop() = server.stop(0)
}

/** A Jellyfin server called Home server, with one user, aki, whose password is "right". */
internal class FakeJellyfin : FakeServer() {
    @Volatile var signedOut = false
    @Volatile var codeEntered = false

    init {
        val signedIn = JSONObject().put("AccessToken", "jellyfin-token")
            .put("User", JSONObject().put("Id", "user-1").put("Name", "aki")).toString()
        answer = { path, body ->
            when (path) {
                "/System/Info/Public" -> 200 to """{"Id":"server-1","ServerName":"Home server","Version":"10.11.0"}"""
                "/Users/AuthenticateByName" ->
                    if (JSONObject(body).getString("Pw") == "right") 200 to signedIn else 401 to ""
                "/QuickConnect/Enabled" -> 200 to "true"
                "/QuickConnect/Initiate" -> 200 to """{"Code":"482917","Secret":"quick"}"""
                "/QuickConnect/Connect" -> 200 to """{"Authenticated":$codeEntered}"""
                "/Users/AuthenticateWithQuickConnect" -> 200 to signedIn
                "/Users/Me" -> if (signedOut) 401 to "" else 200 to "{}"
                "/Sessions/Logout" -> 204 to ""
                else -> 404 to ""
            }
        }
    }
}

/** plex.tv: one pin, approved once [approved], and two made-up servers. */
internal class FakePlexTv : FakeServer() {
    @Volatile var approved = false

    init {
        fun resource(name: String, id: String, owned: Boolean, local: Boolean) = JSONObject()
            .put("name", name).put("provides", "server").put("clientIdentifier", id)
            .put("accessToken", "token-for-$id").put("owned", owned)
            .put("connections", JSONArray().put(JSONObject().put("uri", "http://127.0.0.1:9").put("local", local)))
        answer = { path, _ ->
            when (path) {
                "/api/v2/pins" -> 201 to """{"id":1,"code":"pin-code"}"""
                "/api/v2/pins/1" -> 200 to if (approved) """{"authToken":"account-token"}""" else """{"authToken":null}"""
                "/api/v2/user" -> 200 to """{"id":7,"username":"aki"}"""
                "/api/v2/resources" -> 200 to JSONArray()
                    .put(resource("Living room", "machine-1", owned = true, local = true))
                    .put(resource("Spare room", "machine-2", owned = false, local = false))
                    .toString()
                else -> 404 to ""
            }
        }
    }
}
