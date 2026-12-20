package app.mizune.desktop

import app.mizune.servers.MediaServer
import app.mizune.servers.Playback
import app.mizune.servers.ServerSignedOut
import app.mizune.servers.ServerUnreachable
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * One showing of a video on a media server: its stream through the app's proxy, and what the server
 * is told of the playback. [open] blocks; the rest return at once.
 */
internal class ServerStream(private val app: DesktopApp, private val video: ServerVideo) {
    private class Opened(val server: MediaServer, val playback: Playback, val url: String)

    @Volatile private var opened: Opened? = null
    private var played = false

    /** Where playback starts, in seconds, once [open] has been. */
    @Volatile var startAt = 0.0
        private set

    private val name get() = video.account.name

    /** Asks the server how to play the video, and checks that it will. */
    fun open(): Opening = try {
        val server = app.servers.server(video.account) ?: throw ServerSignedOut()
        val playback = server.playback(video.item.id)
        // where it was left may have moved since it was listed
        val item = runCatching { server.item(video.item.id) }.getOrDefault(video.item)
        val url = app.streams.register(playback.url, playback.headers)
        val refused = refusal(url)
        if (refused != null) {
            app.streams.unregister(url)
            Opening.Failed(refused)
        } else {
            startAt = app.settings.startPosition(video.key, item.position, item.played)
            opened = Opened(server, playback, url)
            Opening.Ready(url, playback)
        }
    } catch (e: ServerUnreachable) {
        failed(e, "Mizune couldn't reach $name.")
    } catch (e: ServerSignedOut) {
        failed(e, "$name needs you to sign in again.")
    } catch (e: Exception) {
        failed(e, "$name wouldn't play this video: ${e.message}")
    }

    private fun failed(error: Exception, message: String): Opening {
        app.logError("play from media server ${video.key}", error)
        return Opening.Failed(message)
    }

    /** Asks for the stream's first byte, and says why if it isn't given. */
    private fun refusal(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Range", "bytes=0-0")
        try {
            val status = connection.responseCode
            if (status < 400) return null
            // the proxy's own answer when nothing answers it
            val text = connection.errorStream?.use { String(it.readNBytes(4096), Charsets.UTF_8) }.orEmpty().trim()
            if (status == 502 && text.isEmpty()) return "Mizune couldn't reach $name."
            return "$name wouldn't play this video: ${words(text) ?: "it answered HTTP $status"}"
        } finally {
            // a server that ignores the range would otherwise send the whole video
            connection.disconnect()
        }
    }

    /** The server's own words in an error's [body], if a person could read them. */
    private fun words(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull()
        return if (json != null) {
            listOf("detail", "message", "title").firstNotNullOfOrNull { json.optString(it).ifBlank { null } }
        } else {
            body.removeSurrounding("\"").takeIf { it.isNotBlank() && it.length <= 200 && !it.startsWith("<") }
        }
    }

    /** The server's own pictures for over the seek bar, once [open] has been. */
    fun previewSource(): PreviewSource = ServerPreviewSource { opened?.let { it.server to it.playback } }

    fun started() = tell("report start") { server, playback -> server.reportStart(playback, startAt) }

    fun progress(position: Double, paused: Boolean) =
        tell("report progress") { server, playback -> server.reportProgress(playback, position, paused) }

    fun stopped(position: Double) = tell("report stop") { server, playback ->
        server.reportStopped(playback, position)
        app.serverLibrary.changed()
    }

    /** The video was watched to the end. */
    fun finished() {
        if (played) return
        played = true
        tell("mark watched") { server, playback ->
            server.setPlayed(playback.itemId, true)
            app.serverLibrary.changed()
        }
    }

    private fun tell(what: String, work: (MediaServer, Playback) -> Unit) {
        val to = opened ?: return
        app.tellServer("$what ${video.key}") { work(to.server, to.playback) }
    }

    /** Closes the stream's address, once any card still being cut from it is done. */
    fun release() {
        val url = opened?.url ?: return
        if (!app.anki.isBusy) return app.streams.unregister(url)
        thread(isDaemon = true, name = "server-stream-release") {
            val deadline = System.currentTimeMillis() + CARD_WAIT_MS
            while (app.anki.isBusy && System.currentTimeMillis() < deadline) Thread.sleep(200)
            app.streams.unregister(url)
        }
    }

    private companion object {
        const val CARD_WAIT_MS = 120_000L
    }
}
