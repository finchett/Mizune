package app.mizune.servers

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import javax.net.ssl.SSLException

/** The requests both signing in to Plex and browsing a Plex Media Server make. */
internal class PlexHttp(private val client: ClientInfo) {
    class Response(
        val status: Int,
        val body: ByteArray,
        /** The body was more than the request's limit, and was left unread. */
        val tooBig: Boolean = false,
    ) {
        val ok get() = status in 200..299

        fun text() = String(body, Charsets.UTF_8)

        fun json(): JSONObject = try {
            JSONObject(text())
        } catch (e: JSONException) {
            throw ServerError("The server's answer wasn't what Plex sends", e)
        }

        fun array(): JSONArray = try {
            JSONArray(text())
        } catch (e: JSONException) {
            throw ServerError("The server's answer wasn't what Plex sends", e)
        }

        /** The object every answer from a Plex Media Server is wrapped in. */
        fun container(): JSONObject =
            json().optJSONObject("MediaContainer") ?: throw ServerError("The server's answer wasn't what Plex sends")

        /**
         * The failure, with Plex's own message when it sent one. plex.tv answers with a list of
         * errors; a media server may answer in JSON, XML or HTML whatever it was asked for.
         */
        fun error(): ServerError {
            val text = text().trim()
            val problem = runCatching { JSONObject(text) }.getOrNull()
            val message = if (problem != null) {
                listOfNotNull(problem.objects("errors").firstOrNull(), problem.optJSONObject("MediaContainer"), problem)
                    .firstNotNullOfOrNull { it.string("message") ?: it.string("error") }
            } else if (text.startsWith("<")) {
                // <Response status="..."/>, or an error page's heading
                (XML_MESSAGE.find(text) ?: HTML_HEADING.find(text))?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            } else {
                text.takeIf { it.isNotEmpty() && it.length <= 200 }
            }
            return ServerError(message ?: "The server answered HTTP $status")
        }
    }

    /** What identifies this install to Plex, and the token once there is one. */
    fun headers(token: String?): Map<String, String> = listOfNotNull(
        "X-Plex-Product" to headerValue(client.appName),
        "X-Plex-Version" to headerValue(client.version),
        "X-Plex-Client-Identifier" to headerValue(client.deviceId),
        "X-Plex-Device-Name" to headerValue(client.deviceName),
        "X-Plex-Platform" to headerValue(platform()),
        token?.let { "X-Plex-Token" to it },
    ).toMap()

    /** Throws only [ServerUnreachable]; the caller decides what a status means. */
    fun request(
        base: String,
        method: String,
        path: String,
        token: String? = null,
        extra: Map<String, String> = emptyMap(),
        limit: Int = Int.MAX_VALUE,
    ): Response {
        try {
            val connection = URL(base + path).openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.requestMethod = method
            // a redirect could take the token to another host
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            (headers(token) + extra).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (method == "POST") {
                connection.doOutput = true
                connection.outputStream.close()
            }
            val status = connection.responseCode
            if (status < 0) throw IOException("Not an HTTP server")
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val bytes = if (connection.contentLengthLong > limit) null else stream?.use { it.readUpTo(limit) } ?: ByteArray(0)
            // or closing it would read on
            if (bytes == null) connection.disconnect()
            return Response(status, bytes ?: ByteArray(0), tooBig = bytes == null)
        } catch (e: SSLException) {
            throw ServerUnreachable("Couldn't make a secure connection to the server. Its certificate may not be trusted.", e)
        } catch (e: IOException) {
            throw ServerUnreachable(cause = e)
        } catch (e: IllegalArgumentException) {
            throw ServerUnreachable("Not a valid address: $base", e)
        } catch (e: ClassCastException) {
            throw ServerUnreachable("Not a web address: $base", e)
        }
    }

    private fun platform(): String =
        if (System.getProperty("java.vm.name") == "Dalvik") "Android" else System.getProperty("os.name").orEmpty()

    /** Headers can only carry ASCII (Android throws on anything else), and device names often aren't. */
    private fun headerValue(value: String): String =
        Normalizer.normalize(value.replace('\u2019', '\''), Normalizer.Form.NFKD)
            .filter { it in ' '..'~' }
            .trim()
            .ifEmpty { "Unknown" }

    private companion object {
        val XML_MESSAGE = Regex("<Response[^>]*\\bstatus=\"([^\"]*)\"")
        val HTML_HEADING = Regex("<h1>([^<]*)</h1>")
    }
}
