package app.mizune.subs.sources

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceLookupTest {
    private class Asked(val path: String, val query: String?, val token: String?)

    private val asked = CopyOnWriteArrayList<Asked>()
    private val files = HashMap<String, String>()
    private var shows = """[{"id":1,"name":"Shizuka na Minato","english_name":"The Quiet Harbour","japanese_name":"静かな港"}]"""
    private var showFiles = "[]"
    private var answerHtml = false

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val query = exchange.requestURI.rawQuery?.let { URLDecoder.decode(it, Charsets.UTF_8) }
            val token = exchange.requestHeaders.getFirst("Authorization")
            asked += Asked(path, query, token)
            val body: String? = when {
                path.startsWith("/api/") && token != TOKEN -> null
                answerHtml -> "<html>not an API</html>"
                path == "/api/entries/search" -> if (query == "query=The Quiet Harbour") shows else "[]"
                path == "/api/entries/1/files" -> showFiles
                path.startsWith("/entry/1/download/") -> files[path.substringAfterLast('/')]
                else -> null
            }
            if (body == null) {
                exchange.sendResponseHeaders(if (path.startsWith("/api/") && token != TOKEN) 401 else 404, -1)
            } else {
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
            exchange.close()
        }
        start()
    }

    private val address = "http://127.0.0.1:${server.address.port}"
    private val source = SubtitleSource("s", "Example", address)

    private val store = object : SourceStore {
        val kept = HashMap<String, String>()
        override val subtitleSources: List<SubtitleSource> get() = listOf(source)
        override var lastSubtitleSourceId: String? = null
        override fun updateSubtitleSources(sources: List<SubtitleSource>) = Unit
        override fun rememberedShow(key: String) = kept[key]
        override fun rememberShow(key: String, value: String) {
            kept[key] = value
        }
    }

    private fun lookup(token: String = TOKEN) = SourceLookup(SourceClient(source, token, "Mizune/test"), store) { listOf("ja", "en") }

    @AfterTest
    fun stop() = server.stop(0)

    /** An SRT whose last line ends at [end] seconds. */
    private fun srt(end: Int) = "1\n00:00:01,000 --> 00:00:03,000\n静かな港\n\n2\n00:${"%02d".format(end / 60 - 1)}:00,000 --> 00:${"%02d".format(end / 60)}:00,000\nおわり\n"

    private fun listFiles(vararg names: String) {
        showFiles = names.joinToString(",", "[", "]") { """{"name":"$it","url":"$address/entry/1/download/$it","size":100}""" }
    }

    @Test
    fun searchesWithTheTokenAndDownloadsWithout() {
        listFiles("Minato - 09.srt")
        files["Minato - 09.srt"] = srt(1440)
        val found = lookup().find(VideoQuery("The Quiet Harbour", episode = 9, duration = 1450.0))
        assertEquals("Minato - 09.srt", found.name)
        assertTrue(found.fits)
        assertEquals(2, found.track.cues.size)
        assertTrue(asked.filter { it.path.startsWith("/api/") }.all { it.token == TOKEN })
        assertNull(asked.single { it.path.startsWith("/entry/") }.token)
    }

    @Test
    fun takesTheFirstFileThatFitsTheVideosLength() {
        listFiles("Minato - 09 (BD).srt", "Minato - 09 (TV).srt", "Minato - 10 (TV).srt")
        files["Minato - 09 (BD).srt"] = srt(1800)
        files["Minato - 09 (TV).srt"] = srt(1440)
        files["Minato - 10 (TV).srt"] = srt(1440)
        val found = lookup().find(VideoQuery("The Quiet Harbour", episode = 9, duration = 1450.0))
        assertEquals("Minato - 09 (TV).srt", found.name)
    }

    @Test
    fun aFileForAnotherCutIsntTakenWithNobodyChoosing() {
        listFiles("Minato - 09 (BD).srt")
        files["Minato - 09 (BD).srt"] = srt(1800)
        val error = assertFailsWith<SourceLookup.NothingThere> {
            lookup().find(VideoQuery("The Quiet Harbour", episode = 9, duration = 1450.0))
        }
        assertEquals("The subtitles Example has for this episode seem to be for another cut of it.", error.message)
    }

    @Test
    fun saysWhatWasMissing() {
        listFiles("Minato - 10.srt")
        assertEquals(
            "Example has no subtitles for this episode.",
            assertFailsWith<SourceLookup.NothingThere> { lookup().find(VideoQuery("The Quiet Harbour", episode = 9)) }.message,
        )
        assertEquals(
            "Example has no show called “Harbour Lights”.",
            assertFailsWith<SourceLookup.NothingThere> { lookup().find(VideoQuery("Harbour Lights", episode = 9)) }.message,
        )
    }

    @Test
    fun theShowChosenIsUsedForTheNextEpisode() {
        listFiles("Minato - 09.srt", "Minato - 10.srt")
        files["Minato - 10.srt"] = srt(1440)
        val chosen = ShowsAndFiles.Entry(1, "Shizuka na Minato", japaneseName = "静かな港")
        lookup().download(chosen, ShowsAndFiles.File("Minato - 10.srt", "$address/entry/1/download/Minato - 10.srt"), VideoQuery("Minato", episode = 10))
        // the source has no show by the name the video gives, but the one chosen for it is remembered
        shows = "[]"
        val (listed, likeliest) = lookup().shows(VideoQuery("Minato", episode = 11))
        assertEquals(listOf(chosen), listed)
        assertEquals(chosen, likeliest)
    }

    @Test
    fun filesComeOnlyFromTheSourcesOwnSite() {
        val client = SourceClient(source, TOKEN, "Mizune/test")
        assertFailsWith<java.io.IOException> { client.download(ShowsAndFiles.File("x.srt", "https://elsewhere.example/x.srt")) }
        // one given by its path is the source's
        files["Minato - 09.srt"] = srt(1440)
        assertTrue(client.download(ShowsAndFiles.File("Minato - 09.srt", "/entry/1/download/Minato - 09.srt")).isNotEmpty())
    }

    @Test
    fun checkingSaysWhatsWrong() {
        lookup().client.check()
        val refused = assertFailsWith<SourceClient.Refused> { lookup("wrong").client.check() }
        assertEquals("Example didn't accept the token.", SourceClient.explain(refused, "Example"))
        answerHtml = true
        val page = assertFailsWith<SourceClient.Refused> { lookup().client.check() }
        assertEquals("Example doesn't have the kind of API Mizune knows at that address.", SourceClient.explain(page, "Example"))
        val nowhere = SourceClient(SubtitleSource("n", "Nowhere", "not an address"), TOKEN, "Mizune/test")
        assertEquals("Nowhere's address isn't a web address.", SourceClient.explain(assertFailsWith<SourceClient.BadAddress> { nowhere.check() }, "Nowhere"))
    }

    private companion object {
        const val TOKEN = "secret-token"
    }
}
