package app.mizune.anki

import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URI

/** Settings checks edits here too, but an older version may have saved an incomplete address. */
fun ankiConnectUri(address: String): URI? {
    val uri = runCatching { URI(address) }.getOrNull() ?: return null
    if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return null
    // HttpURLConnection accepts short IPv4 addresses and names with underscores that URI.host misses.
    val url = runCatching { uri.toURL() }.getOrNull() ?: return null
    val host = url.host
    if (host.isNullOrEmpty()) return null
    if (uri.host == null) {
        for (label in host.removeSuffix(".").split('.')) {
            if (label.isEmpty() || label.startsWith('-') || label.endsWith('-')) return null
            if (label.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) return null
        }
    }
    // URL also accepts an empty or signed port, treating a trailing colon as the default port.
    val server = url.authority.substringAfterLast('@')
    if (server != host) {
        if (url.port !in 1..65535 || server.substringAfterLast(':').any { it !in '0'..'9' }) return null
    }
    return uri
}

actual fun defaultAnkiTransport(): AnkiTransport = AnkiTransport { url, body ->
    val uri = ankiConnectUri(url) ?: throw AnkiException("Invalid AnkiConnect address")
    try {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        // adding a note can run other add-ons' hooks (furigana, pitch), which take a moment
        connection.readTimeout = 30_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.outputStream.use { it.write(body.toByteArray()) }
        if (connection.responseCode == 403) throw AnkiNotAllowed()
        connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } catch (e: ConnectException) {
        throw AnkiUnreachable(e)
    } catch (e: IOException) {
        throw AnkiException("Couldn't reach Anki: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw AnkiException("Not a valid address: $url", e)
    }
}
