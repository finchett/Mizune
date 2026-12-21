package app.mizune.subs.sources

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanguageSearchTest {
    @Test
    fun versionPathsDoNotSelectAProtocolOrRequireADownloadAddress() {
        val root = "https://api.example.test"
        val base = "$root/api/v1"
        assertEquals(null, SubtitleSource.suggestedKind(base))
        assertEquals(null, SubtitleSource.suggestedKind("$base/subtitles"))
        assertEquals(null, SubtitleSource.suggestedKind("$root/api"))
        for (address in listOf(root, base, "$base/subtitles")) {
            val source = SubtitleSource("lang", "English provider", address, SourceKind.LanguageSearch)
            assertEquals(base, source.apiBase)
            assertEquals(base, source.fileBase)
            val list = SubtitleSource("list", "List", address, SourceKind.ShowsAndFiles)
            assertEquals(list.apiBase, list.fileBase)
            assertEquals("https://files.example", list.copy(downloadAddress = "files.example").fileBase)
        }
    }

    @Test
    fun subDLUsesItsOwnDownloadHostWithoutASecondAddress() {
        for (address in listOf("subdl.com", "api.subdl.com", "https://api.subdl.com/api/v1/", "https://api.subdl.com/api/v1/subtitles")) {
            val source = SubtitleSource("s", "Source", address)
            assertEquals(SourceKind.LanguageSearch, source.kind)
            assertEquals("https://api.subdl.com/api/v1", source.apiBase)
            assertEquals("https://dl.subdl.com", SubtitleSource.fromJson(source.toJson()).fileBase)
            assertEquals("https://files.example", source.copy(downloadAddress = "files.example").fileBase)
        }
        val other = SubtitleSource("s", "Source", "https://api.subdl.com.example/api/v1")
        assertEquals(other.apiBase, other.fileBase)
    }

    @Test
    fun savedSubDLApiHostInDownloadFieldStillUsesAuthenticatedDownloads() {
        for (download in listOf("https://api.subdl.com", "api.subdl.com/api/v1/")) {
            val saved = SubtitleSource("s", "SubDL", "api.subdl.com", downloadAddress = download)
            val source = SubtitleSource.fromJson(saved.toJson())
            val client = subDLDownloadClient(source, status = 403)
            val denied = assertFailsWith<SourceClient.Refused> { client.download(ShowsAndFiles.File("ep.srt", "/subtitle/123/456")) }
            assertTrue("denied the subtitle download (403)" in SourceClient.explain(denied, "SubDL"))
        }
    }

    @Test
    fun onlyTheOfficialSubDLDownloadReceivesTheKeyAndItCannotFollowRedirects() {
        val source = SubtitleSource("s", "SubDL", "api.subdl.com")
        val file = ShowsAndFiles.File("episode.srt", "/subtitle/123/456")
        val client = subDLDownloadClient(source, status = 302)
        assertEquals(302, assertFailsWith<SourceClient.Refused> { client.download(file) }.status)
        assertFailsWith<java.io.IOException> { client.download(file.copy(url = "https://dl.subdl.com.example/subtitle/x")) }
        assertFalse(source.authenticatesDownload(URI("https://custom.example/subtitle/x")))
        assertFalse(source.copy(address = "custom.example").authenticatesDownload(URI("https://dl.subdl.com/subtitle/x")))
    }

    private fun subDLDownloadClient(source: SubtitleSource, status: Int) =
        SourceClient(source, "test-key", "Mizune/test") { address ->
            assertEquals("https://dl.subdl.com/subtitle/123/456", address)
            object : HttpURLConnection(URI(address).toURL()) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode(): Int {
                    assertFalse(instanceFollowRedirects)
                    assertEquals("test-key", getRequestProperty("x-api-key"))
                    return status
                }
            }
        }

    @Test
    fun aFilteredSeasonPackCannotReturnAsAnUnfilteredZip() {
        val body = """{"status":true,"subtitles":[{"name":"Pack.zip","url":"/pack.zip","unpack_files":[
            {"name":"other.srt","url":"/other","season":2,"episode":2,"language":"EN"},
            {"name":"Harbour.S01E03.srt","url":"/next","language":"EN"},
            {"name":"Japanese.srt","url":"/ja","language":"Japanese"}
        ]}]}"""
        assertTrue(LanguageSearch.parse(body, VideoQuery("Harbour", 1, 2)).files.isEmpty())
    }

    @Test
    fun missingKeyIsNotANegativeSearchResult() {
        val refused = assertFailsWith<SourceClient.Refused> {
            LanguageSearch.parse("""{"status":false,"error":"api_key_not_found"}""", VideoQuery("test"))
        }
        assertEquals(401, refused.status)
    }

    @Test
    fun searchesAcrossLanguagesAndDownloadsWithoutSendingTheKeyToTheFileHost() {
        val searches = CopyOnWriteArrayList<String>()
        val downloads = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val root = "http://127.0.0.1:${server.address.port}"
        val fileServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val fileRoot = "http://127.0.0.1:${fileServer.address.port}"
        fileServer.createContext("/subtitle/one") { exchange ->
            downloads += listOf(exchange.requestURI.rawQuery.orEmpty(), exchange.requestHeaders.getFirst("Authorization").orEmpty())
            downloads += exchange.requestHeaders.getFirst("x-api-key").orEmpty()
            val body = "1\n00:00:01,000 --> 00:00:02,000\nThis is the translation.\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/") { exchange ->
            val query = URLDecoder.decode(exchange.requestURI.rawQuery.orEmpty(), Charsets.UTF_8)
            var status = 200
            val body = when (exchange.requestURI.path) {
                "/v1/subtitles" -> {
                    searches += query
                    if ("api_key=local-test-token" !in query) {
                        status = 403
                        """{"status":false,"error":"not_authorized"}"""
                    } else if ("film_name=test" in query) {
                        """{"status":false,"error":"can't find movie or tv"}"""
                    } else """{"status":true,"results":[{"sd_id":42,"name":"Harbour","type":"tv"},{"sd_id":55,"name":"Harbour II","type":"tv"}],
                        "subtitles":[{"unpack_files":[
                          {"name":"episode-two.srt","url":"/subtitle/one?api_key=local-test-token","season":1,"episode":2,"language":"EN"},
                          {"name":"episode-three.srt","url":"/subtitle/two","season":1,"episode":3,"language":"EN"},
                          {"name":"japanese.srt","url":"/subtitle/three","season":1,"episode":2,"language":"JA"}
                        ]}]}"""
                }
                else -> {
                    status = 404
                    ""
                }
            }.toByteArray()
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        fileServer.start()
        try {
            val source = SubtitleSource("lang", "English provider", "$root/v1", SourceKind.LanguageSearch, fileRoot)
            assertEquals(source, SubtitleSource.fromJson(source.toJson().apply { remove("tags") }))
            val tagged = source.copy(tags = listOf("English", "anime"))
            assertEquals(tagged, SubtitleSource.fromJson(tagged.toJson()))
            val store = object : SourceStore {
                override val subtitleSources = listOf(source)
                override var lastSubtitleSourceId: String? = null
                override fun updateSubtitleSources(sources: List<SubtitleSource>) = Unit
                override fun rememberedShow(key: String): String? = null
                override fun rememberShow(key: String, value: String) = Unit
            }
            val client = SourceClient(source, "local-test-token", "Mizune/test")
            client.check()
            val lookup = SourceLookup(client, store) { listOf("ja", "en") }
            val query = VideoQuery("Harbour", season = 1, episode = 2)
            val (titles, show) = lookup.shows(query)
            val files = lookup.files(checkNotNull(show), query)
            assertEquals(listOf("en", "ja"), files.map { it.language })
            val file = files.first()
            assertEquals("episode-two.srt", file.name)
            assertEquals("en", file.language)
            assertTrue(lookup.download(show, file, query).decodeToString().contains("This is the translation."))
            assertEquals(listOf("", "", ""), downloads.toList())
            assertTrue(searches.any { "film_name=test" in it && "languages=" !in it && "api_key=local-test-token" in it })
            assertTrue(searches.filterNot { "film_name=test" in it }.all {
                "languages=" !in it && "episode_number=2" in it && "api_key=local-test-token" in it
            })
            assertEquals("/subtitle/one", file.url)
            assertEquals(2, searches.size)
            lookup.files(titles.last(), query)
            assertTrue(searches.any { "sd_id=55" in it })
            assertFalse(searches.any { "languages=" in it })
            assertEquals(403, assertFailsWith<SourceClient.Refused> {
                SourceClient(source, "invalid-test-token", "Mizune/test").check()
            }.status)
        } finally {
            server.stop(0)
            fileServer.stop(0)
        }
    }

    @Test
    fun unpacksOnlyTheMatchingEpisode() {
        val archive = ByteArrayOutputStream()
        ZipOutputStream(archive).use { zip ->
            for (episode in 1..3) {
                zip.putNextEntry(ZipEntry("Season 01/Harbour - 0$episode.srt"))
                zip.write("subtitle $episode".toByteArray())
                zip.closeEntry()
            }
        }
        val pack = SubtitlePack.read(archive.toByteArray().inputStream())
        assertEquals("subtitle 2", pack.matches(VideoQuery("Harbour", 1, 2), "en").single().bytes.decodeToString())
    }
}
