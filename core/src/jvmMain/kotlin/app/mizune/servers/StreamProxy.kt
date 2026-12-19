package app.mizune.servers

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * A small HTTP server on this computer that passes requests for a registered video on to the
 * media server, adding what the server needs to let them in. So the player and the card cutter
 * read a plain local address, never see the token, and need no TLS of their own.
 *
 * Only registered addresses work, and each has a random path that another program can't guess.
 */
class StreamProxy : Closeable {
    private class Route(val url: String, val headers: Map<String, String>)

    private val routes = ConcurrentHashMap<String, Route>()

    /** The connections being served, and which video each is for. */
    private val open = ConcurrentHashMap<Socket, String>()
    private val random = SecureRandom()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @Volatile
    private var closed = false

    init {
        thread("stream-proxy") {
            while (!closed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    if (server.isClosed) break
                    continue
                }
                thread("stream-proxy-connection") { serve(socket) }
            }
        }
    }

    /** The local address at which [upstreamUrl] can be read, fetched with [headers]. */
    fun register(upstreamUrl: String, headers: Map<String, String>): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        val secret = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        routes[secret] = Route(upstreamUrl, headers.toMap())
        return "http://127.0.0.1:${server.localPort}/$secret/video"
    }

    /** Forgets an address [register] gave, and cuts off anything still reading it. */
    fun unregister(url: String) {
        val secret = url.substringBeforeLast('/').substringAfterLast('/')
        routes.remove(secret)
        for ((socket, its) in open) if (its == secret) socket.closeQuietly()
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        routes.clear()
        for (socket in open.keys) socket.closeQuietly()
    }

    private fun serve(socket: Socket) {
        open[socket] = ""
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val request = readLine(input)?.split(' ') ?: return
            val headers = HashMap<String, String>()
            var size = 0
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                size += line.length
                if (size > MAX_HEADERS) return
                headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':', "").trim()
            }
            if (request.size < 3) return respond(output, 400)
            val method = request[0]
            if (method != "GET" && method != "HEAD") return respond(output, 405)
            val parts = request[1].split('/')
            val secret = parts.takeIf { it.size == 3 && it[2] == "video" }?.get(1)
            val route = secret?.let { routes[it] } ?: return respond(output, 404)
            open[socket] = secret
            // unregister may have run between the two lines above
            if (closed || !routes.containsKey(secret)) return
            forward(method, route, headers, output)
        } catch (_: Exception) {
            // the reader hanging up is ordinary, and nothing here may be logged: it holds tokens
        } finally {
            open.remove(socket)
            socket.closeQuietly()
        }
    }

    private fun forward(method: String, route: Route, request: Map<String, String>, output: OutputStream) {
        val connection: HttpURLConnection
        val status: Int
        try {
            connection = connect(method, route, request)
            status = connection.responseCode
            if (status < 0) throw IOException("Not an HTTP server")
        } catch (_: IOException) {
            return respond(output, 502)
        }
        var finished = false
        try {
            val body: InputStream? = when {
                method == "HEAD" -> null
                status < 400 -> connection.inputStream
                else -> connection.errorStream
            }
            val head = StringBuilder("HTTP/1.1 $status ${connection.responseMessage ?: ""}\r\n")
            for (name in PASSED_BACK) {
                // an error without a body mustn't promise the length of one
                if (name == "Content-Length" && method != "HEAD" && body == null) continue
                connection.getHeaderField(name)?.let { head.append("$name: $it\r\n") }
            }
            if (method != "HEAD" && body == null) head.append("Content-Length: 0\r\n")
            head.append("Connection: close\r\n\r\n")
            output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            body?.use {
                val buffer = ByteArray(1 shl 16)
                try {
                    while (true) {
                        val read = it.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                    finished = true
                } finally {
                    // before the stream is closed, which would otherwise read the rest to reuse the connection
                    if (!finished) connection.disconnect()
                }
            }
            output.flush()
        } finally {
            if (!finished) connection.disconnect()
        }
    }

    /** Follows redirects itself, so that the server's headers don't follow to another host. */
    private fun connect(method: String, route: Route, request: Map<String, String>): HttpURLConnection {
        val origin = URL(route.url)
        var url = origin
        var redirects = 0
        while (true) {
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            // Android would otherwise ask for gzip and hide the length
            connection.setRequestProperty("Accept-Encoding", "identity")
            for (name in PASSED_ON) request[name.lowercase()]?.let { connection.setRequestProperty(name, it) }
            if (url.protocol == origin.protocol && url.host == origin.host && url.port == origin.port) {
                for ((name, value) in route.headers) connection.setRequestProperty(name, value)
            }
            val location = connection.getHeaderField("Location")
            if (connection.responseCode !in 300..399 || location == null || redirects++ == 5) return connection
            connection.disconnect()
            url = URL(url, location)
        }
    }

    private fun respond(output: OutputStream, status: Int) {
        val reason = when (status) {
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Bad Gateway"
        }
        output.write("HTTP/1.1 $status $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        output.flush()
    }

    /** One line of the request without its CRLF; null at the end, or if it's absurdly long. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (line.length <= MAX_HEADERS) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) return line.toString().removeSuffix("\r")
            line.append(c.toChar())
        }
        return null
    }

    private fun thread(name: String, run: () -> Unit) {
        Thread(run, name).apply { isDaemon = true }.start()
    }

    private fun Socket.closeQuietly() {
        runCatching { close() }
    }

    private companion object {
        const val MAX_HEADERS = 16 * 1024
        val PASSED_ON = listOf("Range", "If-Range")
        val PASSED_BACK = listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges")
    }
}
