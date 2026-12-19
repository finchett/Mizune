package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StreamProxyTest {
    private val video = ByteArray(300_000) { (it % 251).toByte() }
    private val auth = mapOf("Authorization" to "MediaBrowser Token=\"secret-token\"")

    private fun upstream() = FakeHttp { request ->
        val range = request.headers["range"]
        when {
            request.path == "/missing" -> Reply(404, "no such video".toByteArray())
            request.path == "/broken" -> Reply(500)
            request.path == "/moved" -> Reply(302, headers = mapOf("Location" to "/video"))
            range != null -> {
                val (from, to) = range.removePrefix("bytes=").split('-')
                val start = from.toInt()
                val end = to.toIntOrNull() ?: (video.size - 1)
                Reply(
                    206,
                    video.copyOfRange(start, end + 1),
                    mapOf("Content-Type" to "video/x-matroska", "Content-Range" to "bytes $start-$end/${video.size}"),
                )
            }
            else -> Reply(200, video, mapOf("Content-Type" to "video/x-matroska", "Accept-Ranges" to "bytes"))
        }
    }

    private fun open(url: String, method: String = "GET", headers: Map<String, String> = emptyMap()) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }

    private fun proxied(path: String = "/video", test: (StreamProxy, String, FakeHttp) -> Unit) {
        upstream().use { fake -> StreamProxy().use { proxy -> test(proxy, proxy.register(fake.address + path, auth), fake) } }
    }

    @Test
    fun passesTheWholeVideoWithTheServersHeadersOnly() = proxied { _, url, fake ->
        assertTrue(url.matches(Regex("""http://127\.0\.0\.1:\d+/[0-9a-f]{32}/video""")))
        val connection = open(url, headers = mapOf("Authorization" to "the client's own", "Cookie" to "a=b", "X-Emby-Token" to "x"))
        assertEquals(200, connection.responseCode)
        assertEquals("video/x-matroska", connection.contentType)
        assertEquals("bytes", connection.getHeaderField("Accept-Ranges"))
        assertEquals(video.size, connection.contentLength)
        assertArrayEquals(video, connection.inputStream.readBytes())
        val sent = fake.requests.single().headers
        assertEquals(auth["Authorization"], sent["authorization"])
        assertNull(sent["cookie"])
        assertNull(sent["x-emby-token"])
    }

    @Test
    fun passesRanges() = proxied { _, url, _ ->
        val connection = open(url, headers = mapOf("Range" to "bytes=100-199"))
        assertEquals(206, connection.responseCode)
        assertEquals("bytes 100-199/${video.size}", connection.getHeaderField("Content-Range"))
        assertEquals(100, connection.contentLength)
        assertArrayEquals(video.copyOfRange(100, 200), connection.inputStream.readBytes())
    }

    @Test
    fun answersHead() = proxied { _, url, fake ->
        val connection = open(url, "HEAD")
        assertEquals(200, connection.responseCode)
        assertEquals(video.size, connection.contentLength)
        assertEquals("HEAD", fake.requests.single().method)
    }

    @Test
    fun passesErrorsThrough() {
        proxied("/missing") { _, url, _ ->
            val connection = open(url)
            assertEquals(404, connection.responseCode)
            assertEquals("no such video", connection.errorStream.readBytes().toString(Charsets.UTF_8))
        }
        proxied("/broken") { _, url, _ -> assertEquals(500, open(url).responseCode) }
        StreamProxy().use { proxy -> assertEquals(502, open(proxy.register(FakeHttp.deadAddress(), auth)).responseCode) }
    }

    @Test
    fun followsARedirectOnTheSameServer() = proxied("/moved") { _, url, fake ->
        assertArrayEquals(video, open(url).inputStream.readBytes())
        assertEquals(auth["Authorization"], fake.requests.last().headers["authorization"])
    }

    @Test
    fun servesOnlyWhatIsRegistered() = proxied { proxy, url, fake ->
        assertEquals(404, open(url.replace("/video", "/other")).responseCode)
        assertEquals(404, open(url.substringBeforeLast('/').substringBeforeLast('/') + "/${"0".repeat(32)}/video").responseCode)
        assertEquals(405, open(url, "DELETE").responseCode)
        proxy.unregister(url)
        assertEquals(404, open(url).responseCode)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun stopsListeningWhenClosed() = proxied { proxy, url, _ ->
        proxy.close()
        assertThrows(IOException::class.java) { open(url).responseCode }
    }

    @Test
    fun letsGoOfTheServerWhenTheReaderHangsUp() {
        val letGo = CountDownLatch(1)
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/") { exchange ->
            try {
                exchange.sendResponseHeaders(200, 1L shl 30)
                val chunk = ByteArray(1 shl 16)
                repeat(1 shl 14) { exchange.responseBody.write(chunk) }
            } catch (_: IOException) {
                letGo.countDown()
            }
        }
        server.start()
        val uncaught = mutableListOf<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        try {
            StreamProxy().use { proxy ->
                val url = URL(proxy.register("http://127.0.0.1:${server.address.port}/", auth))
                Socket(url.host, url.port).use { socket ->
                    socket.getOutputStream().write("GET ${url.path} HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                    assertTrue(socket.getInputStream().read(ByteArray(1024)) > 0)
                }
                assertTrue(letGo.await(10, TimeUnit.SECONDS))
                assertTrue(uncaught.isEmpty())
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
