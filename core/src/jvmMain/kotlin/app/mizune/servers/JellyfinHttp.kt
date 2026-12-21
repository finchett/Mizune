package app.mizune.servers

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.SSLException

/** The requests both signing in and browsing make to a Jellyfin server. */
internal class JellyfinHttp(private val client: ClientInfo) {
    class Response(
        val status: Int,
        val body: ByteArray,
        val location: String?,
        /** The body was more than the request's limit, and was left unread. */
        val tooBig: Boolean = false,
    ) {
        val ok get() = status in 200..299

        fun text() = String(body, Charsets.UTF_8)

        fun json(): JSONObject = try {
            JSONObject(text())
        } catch (e: JSONException) {
            throw ServerError("The server's answer wasn't what a Jellyfin server sends", e)
        }

        /** The failure, with the server's own words when it sent some a person could read. */
        fun error(): ServerError {
            val text = text().trim()
            val problem = runCatching { JSONObject(text) }.getOrNull()
            val message = if (problem != null) {
                problem.string("detail") ?: problem.string("message") ?: problem.string("title")
            } else {
                text.removeSurrounding("\"").takeIf { it.isNotBlank() && it.length <= 200 && !it.startsWith("<") }
            }
            return ServerError(message ?: "The server answered HTTP $status")
        }
    }

    /**
     * The only form of authentication Jellyfin 12 accepts by default. The values are
     * percent-encoded, which the server undoes, so that quotes and non-Latin device names survive.
     */
    fun authorization(token: String?): String {
        val fields = listOfNotNull(
            "Client" to client.appName,
            "Device" to client.deviceName,
            "DeviceId" to client.deviceId,
            "Version" to client.version,
            token?.let { "Token" to it },
        )
        return "MediaBrowser " + fields.joinToString(", ") { (name, value) -> "$name=\"${encode(value)}\"" }
    }

    /** Throws only [ServerUnreachable]; the caller decides what a status means. */
    fun request(
        base: String,
        method: String,
        path: String,
        token: String? = null,
        body: JSONObject? = null,
        readTimeout: Int = 20_000,
        limit: Int = Int.MAX_VALUE,
    ): Response {
        try {
            val connection = URL(base + path).openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = readTimeout
            connection.requestMethod = method
            // a redirect could take the token to another host
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", authorization(token))
            connection.setRequestProperty("Accept", "application/json, */*")
            if (method == "POST") {
                connection.doOutput = true
                if (body != null) connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body?.toString()?.toByteArray() ?: ByteArray(0)) }
            }
            val status = connection.responseCode
            if (status < 0) throw IOException("Not an HTTP server")
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val bytes = if (connection.contentLengthLong > limit) null else stream?.use { it.readUpTo(limit) } ?: ByteArray(0)
            // or closing it would read on
            if (bytes == null) connection.disconnect()
            return Response(status, bytes ?: ByteArray(0), connection.getHeaderField("Location"), tooBig = bytes == null)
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

    companion object {
        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

/** The string at [key], or null when it's missing, JSON null or empty. */
internal fun JSONObject.string(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

internal fun JSONObject.int(key: String): Int? = if (isNull(key)) null else optInt(key)

internal fun JSONObject.objects(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}
