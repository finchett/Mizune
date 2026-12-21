package app.mizune.subs.sources

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SubtitlePackTest {
    private val query = VideoQuery("Harbour", season = 2, episode = 3)

    private fun zip(vararg paths: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            paths.forEach { path ->
                zip.putNextEntry(ZipEntry(path))
                zip.write("1\n00:00:01,000 --> 00:00:02,000\nThis is the subtitle from $path.\n".toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun seasonsLanguagesAndNestedFilesStaySeparate() {
        val bytes = zip(
            "Season 1/English/03.srt", "Season 2/Japanese/03.srt", "Season 2/English/03.ass",
            "Season 2/English/Episode 4.vtt", "__MACOSX/._03.srt", "README.txt",
        )
        val pack = SubtitlePack.read(bytes.inputStream())
        assertEquals(4, pack.files.size)
        assertEquals("03.ass", pack.matches(query, "en").single().name)
        assertEquals("Episode 4.vtt", pack.matches(query.copy(episode = 4), "en").single().name)
        assertEquals(2, pack.matches(query.copy(season = null), "en").size)
        assertEquals(2, pack.matches(query, null).size)
        assertTrue(pack.matches(query.copy(episode = 5), "en").isEmpty())
    }

    @Test
    fun refusesUnusableAndOversizedCollections() {
        assertFailsWith<SubtitlePack.Invalid> { SubtitlePack.read(zip("other.txt").inputStream()) }
        val bytes = zip(*Array(301) { "$it.srt" })
        assertFailsWith<SubtitlePack.Invalid> { SubtitlePack.read(bytes.inputStream()) }
    }

    @Test
    fun fallsBackToSeasonSearchAndSelectsTheEpisodeFromMetadataOrZip() {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/subtitles") { exchange ->
            val parameters = exchange.requestURI.rawQuery
            requests += parameters
            val response = (if ("film_name=Unnumbered" in parameters && "full_season=1" in parameters) {
                """{"status":true,"results":[{"sd_id":5,"name":"Unnumbered","type":"tv"}],"subtitles":[
                  {"name":"All.zip","season":2,"full_season":true,"unpack_files":[
                    {"name":"First.srt","url":"/first"},{"name":"Last.srt","url":"/last"}
                  ]}]}"""
            } else if ("full_season=1" !in parameters) {
                """{"status":false,"error":"no subtitles"}"""
            } else {
                """{"status":true,"results":[{"sd_id":4,"name":"Harbour","type":"tv"}],"subtitles":[
                  {"name":"Harbour.zip","season":2,"full_season":true,"episode":1,"url":"/download"},
                  {"name":"Unpacked.zip","season":2,"full_season":true,"unpack_files":[
                    {"name":"Some Title.srt","url":"/a","episode":3},
                    {"name":"Other Title.srt","url":"/b","episode":4}
                  ]},
                  {"name":"Wrong.zip","season":2,"episode_from":4,"episode_end":6,"url":"/wrong"}]}"""
            }).toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.createContext("/download") { exchange ->
            val body = zip("Harbour.S01E03.en.srt", "Harbour.S02E03.en.srt", "Harbour.S02E04.en.srt")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val source = SubtitleSource("s", "Source", "http://127.0.0.1:${server.address.port}", SourceKind.LanguageSearch)
            val client = SourceClient(source, "test", "Mizune/test")
            val results = client.searchByTitle(query, query.show)
            assertEquals(2, requests.size)
            assertTrue("episode_number=3" in requests.first())
            assertTrue("episode_number=" !in requests.last() && "full_season=1" in requests.last())
            assertTrue(requests.all { "season_number=2" in it && "languages=" !in it })
            assertEquals(listOf("Harbour.zip", "Some Title.srt"), results.files.map { it.name })
            assertEquals("Unpacked.zip", results.files.last().pack)
            val store = object : SourceStore {
                override val subtitleSources = listOf(source)
                override var lastSubtitleSourceId: String? = null
                override fun updateSubtitleSources(sources: List<SubtitleSource>) = Unit
                override fun rememberedShow(key: String): String? = null
                override fun rememberShow(key: String, value: String) = Unit
            }
            val found = SourceLookup(client, store) { listOf("en") }.find(query)
            assertEquals("Harbour.S02E03.en.srt", found.name)
            assertTrue("S02E03" in found.track.cues.single().text)

            val lookup = SourceLookup(client, store) { listOf("ja") }
            val unnumbered = query.copy(show = "Unnumbered", language = "en")
            val entry = checkNotNull(lookup.shows(unnumbered).second)
            assertTrue(requests.takeLast(2).all { "languages=EN" in it })
            assertTrue(lookup.files(entry, unnumbered).isEmpty())
            val choices = lookup.choices(entry, unnumbered)
            assertTrue(choices.wholeSeason)
            assertEquals(listOf("First.srt", "Last.srt"), choices.files.map { it.name })
        } finally {
            server.stop(0)
        }
    }
}
