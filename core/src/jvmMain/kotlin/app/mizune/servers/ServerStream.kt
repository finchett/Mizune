package app.mizune.servers

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** How far opening a video has got: a media server is asked for its own before it can load. */
sealed interface Opening {
    data object Waiting : Opening

    /** Loading from [source]; [playback] is what a media server said of it. */
    class Ready(val source: String, val playback: Playback? = null) : Opening

    /** Keep the server's own response separate from the explanation shown by the player. */
    sealed class Failed(val server: String) : Opening {
        class Unreachable(server: String) : Failed(server)
        class SignedOut(server: String) : Failed(server)
        class Refused(server: String, val reason: String) : Failed(server)
        class HttpError(server: String, val status: Int) : Failed(server)
    }
}

/**
 * One showing of a video on a media server: its stream through the app's [proxy], and what the
 * server is told of the playback. [open] blocks; the rest return at once.
 */
class ServerStream(
    private val copy: ServerCopy,
    private val connect: () -> MediaServer?,
    private val proxy: () -> StreamProxy,
    /** Where to start, from what's kept here and what the server says. */
    private val from: (ServerItem) -> Double,
    /** Runs work that tells the server something, one at a time and in order. */
    private val report: (what: String, work: () -> Unit) -> Unit,
    /** Told when what the servers list may have changed. */
    private val changed: () -> Unit,
    /** Whether a card is being cut from the stream. */
    private val cutting: () -> Boolean,
    private val logError: (String, Throwable) -> Unit,
) {
    private class Opened(val server: MediaServer, val playback: Playback, val url: String)

    @Volatile private var opened: Opened? = null
    private var played = false

    /** Where playback starts, in seconds, once [open] has been. */
    @Volatile var startAt = 0.0
        private set

    private val name get() = copy.account.name
    private val key get() = ServerKeys.of(copy.account, copy.item.id)

    /** The server and how it said to play the video, once [open] has been. */
    val connection: Pair<MediaServer, Playback>? get() = opened?.let { it.server to it.playback }

    /** Asks the server how to play the video, and checks that it will. */
    fun open(): Opening = try {
        val server = connect() ?: throw ServerSignedOut()
        val playback = server.playback(copy.item.id)
        // where it was left may have moved since it was listed
        val item = runCatching { server.item(copy.item.id) }.getOrDefault(copy.item)
        val url = proxy().register(playback.url, playback.headers)
        val refused = refusal(url)
        if (refused != null) {
            proxy().unregister(url)
            refused
        } else {
            startAt = from(item)
            opened = Opened(server, playback, url)
            Opening.Ready(url, playback)
        }
    } catch (e: ServerUnreachable) {
        failed(e, Opening.Failed.Unreachable(name))
    } catch (e: ServerSignedOut) {
        failed(e, Opening.Failed.SignedOut(name))
    } catch (e: Exception) {
        failed(e, Opening.Failed.Refused(name, e.message ?: e.toString()))
    }

    private fun failed(error: Exception, failure: Opening.Failed): Opening {
        logError("play from media server $key", error)
        return failure
    }

    /** Asks for the stream's first byte, and says why if it isn't given. */
    private fun refusal(url: String): Opening.Failed? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Range", "bytes=0-0")
        try {
            val status = connection.responseCode
            if (status < 400) return null
            // the proxy's own answer when nothing answers it
            val text = connection.errorStream?.use { stream ->
                // no readNBytes before Android 13
                val bytes = ByteArray(4096)
                var length = 0
                while (length < bytes.size) {
                    val read = stream.read(bytes, length, bytes.size - length)
                    if (read < 0) break
                    length += read
                }
                String(bytes, 0, length, Charsets.UTF_8)
            }.orEmpty().trim()
            if (status == 502 && text.isEmpty()) return Opening.Failed.Unreachable(name)
            return words(text)?.let { Opening.Failed.Refused(name, it) } ?: Opening.Failed.HttpError(name, status)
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

    fun started() = tell("report start") { server, playback -> server.reportStart(playback, startAt) }

    fun progress(position: Double, paused: Boolean) =
        tell("report progress") { server, playback -> server.reportProgress(playback, position, paused) }

    fun stopped(position: Double) = tell("report stop") { server, playback ->
        server.reportStopped(playback, position)
        changed()
    }

    /** The video was watched to the end. */
    fun finished() {
        if (played) return
        played = true
        tell("mark watched") { server, playback ->
            server.setPlayed(playback.itemId, true)
            changed()
        }
    }

    private fun tell(what: String, work: (MediaServer, Playback) -> Unit) {
        val to = opened ?: return
        report("$what $key") { work(to.server, to.playback) }
    }

    /** Closes the stream's address, once any card still being cut from it is done. */
    fun release() {
        val url = opened?.url ?: return
        if (!cutting()) return proxy().unregister(url)
        thread(isDaemon = true, name = "server-stream-release") {
            val deadline = System.currentTimeMillis() + CARD_WAIT_MS
            while (cutting() && System.currentTimeMillis() < deadline) Thread.sleep(200)
            proxy().unregister(url)
        }
    }

    private companion object {
        const val CARD_WAIT_MS = 120_000L
    }
}
