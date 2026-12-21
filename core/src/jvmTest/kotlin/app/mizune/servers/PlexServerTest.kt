package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import app.mizune.subs.SubtitleFiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexServerTest {
    private val client = ClientInfo("1.2", "Test laptop", "device-1")

    private fun account(vararg addresses: String) =
        ServerAccount("local-1", ServerKind.Plex, "Home server", "machine-1", addresses.toList(), "7", "Sample")

    /** What the server was asked, apart from who it is. */
    private val FakeHttp.asked get() = requests.filter { it.path != "/identity" }

    private fun identity(machine: String) = container(""""machineIdentifier":"$machine"""")

    /** A server that says it's the account's own and answers the rest as [handle] does. */
    private fun thisServer(handle: (FakeHttp.Request) -> Reply) = FakeHttp { request ->
        if (request.path == "/identity") identity("machine-1") else handle(request)
    }

    private fun withServer(handle: (FakeHttp.Request) -> Reply, test: (PlexServer, FakeHttp) -> Unit) {
        thisServer(handle).use { fake ->
            test(PlexServer(account(fake.address), "secret-token", client), fake)
            assertTrue(fake.requests.none { it.path == "/identity" && "x-plex-token" in it.headers })
            assertTrue(fake.requests.none { "secret-token" in it.query || it.query.lowercase().contains("x-plex-token") })
        }
    }

    private fun container(body: String) = Reply("""{"MediaContainer":{$body}}""")

    private val episode = """
        {"ratingKey":"30","type":"episode","title":"Episode One","grandparentTitle":"Show Name","grandparentRatingKey":"10",
         "parentTitle":"Season 1","parentRatingKey":"20","index":1,"parentIndex":1,"duration":1440000,"viewOffset":90500,
         "thumb":"/library/metadata/30/thumb/1700000000","year":2020}"""

    private val playable = """
        {"ratingKey":"30","type":"episode","title":"Episode One","duration":1440000,"Media":[{"id":5,"container":"mkv","Part":[
         {"id":6,"key":"/library/parts/6/1700000000/file.mkv","duration":1440000,"Stream":[
          {"id":100,"streamType":1,"index":0,"codec":"h264"},
          {"id":101,"streamType":3,"index":2,"codec":"ass","languageCode":"jpn","title":"Full v1.5","default":true},
          {"id":102,"streamType":3,"index":3,"codec":"pgs","languageCode":"eng","displayTitle":"English (PGS)"},
          {"id":103,"streamType":3,"codec":"srt","languageCode":"jpn","displayTitle":"Japanese (SRT External)","key":"/library/streams/103"},
          {"id":104,"streamType":3,"codec":"srt","key":"https://elsewhere.test/a.srt"}
         ]}]}]}"""

    private fun playing(request: FakeHttp.Request): Reply = when (request.path) {
        "/library/metadata/30" -> container(""""size":1,"Metadata":[$playable]""")
        "/library/streams/103" -> Reply(200, "1\n00:00:01,000 --> 00:00:02,000\nこんにちは\n".toByteArray())
        else -> Reply(200)
    }

    @Test
    fun listsShowAndFilmLibraries() = withServer({
        container(
            """"size":3,"Directory":[
            {"key":"1","type":"show","title":"Shows"},
            {"key":"2","type":"movie","title":"Films"},
            {"key":"3","type":"artist","title":"Songs"}]""",
        )
    }) { server, fake ->
        val libraries = server.libraries()
        assertEquals(listOf("Shows", "Films"), libraries.map { it.name })
        assertEquals(listOf(ItemType.Show, ItemType.Film), libraries.map { it.holds })
        val request = fake.asked.single()
        assertEquals("/library/sections", request.path)
        assertEquals("secret-token", request.headers["x-plex-token"])
        assertEquals("device-1", request.headers["x-plex-client-identifier"])
        assertEquals("application/json", request.headers["accept"])
    }

    @Test
    fun readsEveryPage() {
        val count = 450
        withServer({ request ->
            val start = request.headers.getValue("x-plex-container-start").toInt()
            val size = request.headers.getValue("x-plex-container-size").toInt()
            val items = (start until minOf(start + size, count))
                .joinToString(",") { """{"ratingKey":"$it","type":"show","title":"Show $it"}""" }
            container(""""totalSize":$count,"Metadata":[$items]""")
        }) { server, fake ->
            val shows = server.children(ServerItem("1", ItemType.Folder, "Shows", holds = ItemType.Show))
            assertEquals(count, shows.size)
            assertEquals("449", shows.last().id)
            assertEquals(listOf("0", "200", "400"), fake.asked.map { it.headers["x-plex-container-start"] })
            assertEquals("/library/sections/1/all", fake.asked[0].path)
        }
    }

    @Test
    fun readsShowsSeasonsEpisodesAndFilms() = withServer({ request ->
        when (request.path) {
            "/library/sections/1/all" -> container(
                """"Metadata":[{"ratingKey":"10","type":"show","title":"Show Name","year":2020,"viewCount":3,
                "leafCount":2,"viewedLeafCount":1,"thumb":"/library/metadata/10/thumb/1"}]""",
            )
            "/library/metadata/10/children" -> container(
                """"Directory":[{"title":"All episodes"}],"Metadata":[{"ratingKey":"20","type":"season","title":"Season 1",
                "index":1,"parentRatingKey":"10","parentTitle":"Show Name","leafCount":2,"viewedLeafCount":2}]""",
            )
            "/library/metadata/20/children" -> container(""""Metadata":[$episode]""")
            "/library/metadata/40" -> container(
                """"Metadata":[{"ratingKey":"40","type":"movie","title":"A Film","viewCount":1,"duration":6000000}]""",
            )
            else -> Reply(404)
        }
    }) { server, _ ->
        val show = server.children(ServerItem("1", ItemType.Folder, "Shows")).single()
        assertEquals(ItemType.Show, show.type)
        assertFalse(show.played)
        assertEquals(2, show.episodes)
        assertEquals(1, show.watchedEpisodes)
        assertTrue(show.hasImage)
        val season = server.children(show).single()
        assertEquals(
            ServerItem("20", ItemType.Season, "Season 1", "10", "Show Name", seasonIndex = 1, played = true),
            season,
        )
        assertEquals(
            ServerItem(
                "30", ItemType.Episode, "Episode One", "10", "Show Name", "20", "Season 1",
                episodeIndex = 1, seasonIndex = 1, runtime = 1440.0, position = 90.5,
                imageTag = "/library/metadata/30/thumb/1700000000", year = 2020,
            ),
            server.children(season).single(),
        )
        val film = server.item("40")
        assertEquals(ItemType.Film, film.type)
        assertTrue(film.played)
        assertEquals(6000.0, film.runtime!!, 0.0)
    }

    @Test
    fun readsAShowsYearAndProviderIds() = withServer({
        container(
            """"Metadata":[{"ratingKey":"10","type":"show","title":"Show Name","year":2019,"guid":"plex://show/abc",
            "Guid":[{"id":"tvdb://12"},{"id":"tmdb://7"},{"id":"other://1"}]}]""",
        )
    }) { server, fake ->
        val show = server.children(ServerItem("1", ItemType.Folder, "Shows", holds = ItemType.Show)).single()
        assertEquals(2019, show.year)
        assertEquals(mapOf("tvdb" to "12", "tmdb" to "7"), show.providerIds)
        assertTrue(fake.asked.single().query.contains("includeGuids=1"))
    }

    @Test
    fun readsContinueWatching() = withServer({
        container(""""Hub":[{"Metadata":[$episode]}]""")
    }) { server, fake ->
        assertEquals(listOf("30"), server.resume().map { it.id })
        assertEquals("/hubs/continueWatching", fake.asked.single().path)
    }

    @Test
    fun fallsBackToOnDeck() = withServer({ request ->
        if (request.path == "/library/onDeck") container(""""Metadata":[$episode]""") else Reply(404)
    }) { server, fake ->
        assertEquals(listOf("30"), server.resume().map { it.id })
        assertEquals(listOf("/hubs/continueWatching", "/library/onDeck"), fake.asked.map { it.path })
    }

    @Test
    fun readsNextUp() = withServer({
        container(""""Metadata":[{"ratingKey":"10","type":"show","title":"Show Name","OnDeck":{"Metadata":$episode}}]""")
    }) { server, fake ->
        assertEquals("30", server.nextUp("10")?.id)
        assertEquals("includeOnDeck=1", fake.asked.single().query)
    }

    @Test
    fun readsPlayback() = withServer(::playing) { server, fake ->
        val playback = server.playback("30")
        assertEquals("${fake.address}/library/parts/6/1700000000/file.mkv", playback.url)
        assertEquals("secret-token", playback.headers["X-Plex-Token"])
        assertEquals("device-1", playback.headers["X-Plex-Client-Identifier"])
        assertEquals("mkv", playback.container)
        assertEquals(1440.0, playback.duration!!, 0.0)
        assertEquals("6", playback.mediaSourceId)
        val subtitles = playback.subtitles
        assertEquals(listOf(2, 3, 4, 5), subtitles.map { it.index })
        assertEquals(listOf(false, true, false, false), subtitles.map { it.picture })
        assertEquals(listOf(false, false, true, true), subtitles.map { it.external })
        assertEquals(listOf(true, false, false, false), subtitles.map { it.default })
        assertEquals(listOf(null, null, "/library/streams/103", null), subtitles.map { it.path })
        assertEquals("jpn", subtitles[0].language)
        assertEquals("English (PGS)", subtitles[1].title)
    }

    @Test
    fun fetchesOnlyExternalSubtitleText() = withServer(::playing) { server, fake ->
        val playback = server.playback("30")
        val (embedded, picture, external, elsewhere) = playback.subtitles
        assertNull(server.subtitleText(playback, embedded))
        assertNull(server.subtitleText(playback, picture))
        assertNull(server.subtitleText(playback, elsewhere))
        assertEquals(1, fake.asked.size)

        val text = server.subtitleText(playback, external)!!
        assertEquals("/library/streams/103", fake.requests.last().path)
        assertEquals("secret-token", fake.requests.last().headers["x-plex-token"])
        val track = SubtitleFiles.parseSidecar(text.fileName, text.text)!!
        assertEquals("jpn", track.language)
        assertEquals("こんにちは", track.cues.single().text)
    }

    @Test
    fun reportsProgressAndPlayedState() = withServer(::playing) { server, fake ->
        val playback = server.playback("30")
        server.reportStart(playback, 0.0)
        server.reportProgress(playback, 90.5, paused = true)
        server.reportProgress(playback, 91.0, paused = false)
        server.reportStopped(playback, 100.0)
        server.setPlayed("30", true)
        server.setPlayed("30", false)
        server.signOut()
        val reports = fake.asked.drop(1)
        assertTrue(reports.all { it.method == "GET" })
        val common = "ratingKey=30&key=%2Flibrary%2Fmetadata%2F30"
        val end = "&duration=1440000&identifier=com.plexapp.plugins.library"
        assertEquals(
            listOf(
                "/:/timeline?$common&state=playing&time=0$end",
                "/:/timeline?$common&state=paused&time=90500$end",
                "/:/timeline?$common&state=playing&time=91000$end",
                "/:/timeline?$common&state=stopped&time=100000$end",
                "/:/scrobble?key=30&identifier=com.plexapp.plugins.library",
                "/:/unscrobble?key=30&identifier=com.plexapp.plugins.library",
            ),
            reports.map { "${it.path}?${it.query}" },
        )
    }

    @Test
    fun fetchesScaledImages() = withServer({ request ->
        when (request.path) {
            "/library/metadata/30" -> container(""""Metadata":[$episode]""")
            "/photo/:/transcode" -> Reply(200, byteArrayOf(1, 2, 3))
            else -> Reply(404)
        }
    }) { server, fake ->
        assertArrayEquals(byteArrayOf(1, 2, 3), server.image("30", 320))
        assertEquals(
            "url=%2Flibrary%2Fmetadata%2F30%2Fthumb%2F1700000000&width=320&height=180&minSize=1&upscale=1",
            fake.requests.last().query,
        )
        assertNull(server.image("31", 320))
    }

    @Test
    fun fallsBackToThePictureItself() {
        var there = true
        withServer({ request ->
            when (request.path) {
                "/library/metadata/30" -> container(""""Metadata":[$episode]""")
                "/library/metadata/30/thumb/1700000000" -> if (there) Reply(200, byteArrayOf(4)) else Reply(404)
                else -> Reply(500)
            }
        }) { server, _ ->
            assertArrayEquals(byteArrayOf(4), server.image("30", 320))
            there = false
            assertNull(server.image("30", 320))
        }
    }

    @Test
    fun checksThatTheRightServerAnswers() {
        fun handle(machine: String): (FakeHttp.Request) -> Reply = { request ->
            if (request.path == "/identity") identity(machine) else container(""""size":0""")
        }
        FakeHttp(handle("another")).use { other ->
            FakeHttp(handle("machine-1")).use { right ->
                val server = PlexServer(account(other.address, right.address), "secret-token", client)
                assertEquals(ServerStatus.Ok, server.check())
                assertEquals(listOf("/identity"), other.requests.map { it.path })
                assertTrue(other.requests.none { "x-plex-token" in it.headers })
                assertNull(right.requests.first().headers["x-plex-token"])
                server.libraries()
                assertEquals(1, other.requests.size)
            }
        }
    }

    @Test
    fun mapsRefusalsAndFailures() {
        withServer({ Reply(401) }) { server, _ ->
            assertThrows(ServerSignedOut::class.java) { server.libraries() }
            assertThrows(ServerSignedOut::class.java) { server.playback("30") }
            assertThrows(ServerSignedOut::class.java) { server.image("30", 100) }
            assertEquals(ServerStatus.SignedOut, server.check())
        }
        val refusal = "Remote playback needs a Plex Pass"
        for (reply in listOf(
            Reply("""{"MediaContainer":{"message":"$refusal"}}""", 403),
            Reply("""{"errors":[{"message":"$refusal"}]}""", 403),
            Reply("""<?xml version="1.0"?><Response code="403" status="$refusal"/>""", 403),
            Reply("<html><head><title>Forbidden</title></head><body><h1>$refusal</h1></body></html>", 403),
        )) {
            withServer({ reply }) { server, _ ->
                assertEquals(refusal, assertThrows(ServerError::class.java) { server.playback("30") }.message)
            }
        }
        withServer({ Reply(503) }) { server, _ ->
            assertEquals("The server answered HTTP 503", assertThrows(ServerError::class.java) { server.libraries() }.message)
            assertEquals(ServerStatus.Unreachable, server.check())
        }
        val dead = PlexServer(account(FakeHttp.deadAddress()), "secret-token", client)
        assertThrows(ServerUnreachable::class.java) { dead.libraries() }
        assertEquals(ServerStatus.Unreachable, dead.check())
    }

    @Test
    fun usesTheNextAddressWhenOneDoesntAnswer() {
        thisServer(::playing).use { fake ->
            val server = PlexServer(account(FakeHttp.deadAddress(), fake.address), "secret-token", client)
            assertTrue(server.playback("30").url.startsWith(fake.address))
        }
    }

    @Test
    fun neverSendsTheTokenToAnotherMachine() {
        val others = listOf(identity("another"), Reply(404), Reply("not Plex"), container(""))
        for (answer in others) {
            FakeHttp { request -> if (request.path == "/identity") answer else playing(request) }.use { other ->
                val alone = PlexServer(account(FakeHttp.deadAddress(), other.address), "secret-token", client)
                assertThrows(ServerUnreachable::class.java) { alone.libraries() }
                assertThrows(ServerUnreachable::class.java) { alone.playback("30") }
                thisServer(::playing).use { right ->
                    val server = PlexServer(
                        account(FakeHttp.deadAddress(), other.address, right.address), "secret-token", client,
                    )
                    assertTrue(server.playback("30").url.startsWith(right.address))
                }
                assertTrue(other.requests.all { it.path == "/identity" && "x-plex-token" !in it.headers })
            }
        }
    }

    @Test
    fun aCheckForgetsAnAddressThatDoesntAnswer() {
        var machine: String? = "machine-1"
        FakeHttp { request ->
            // throwing drops the connection, as for a server that has gone away
            val here = machine ?: error("away")
            if (request.path == "/identity") identity(here) else container(""""size":0""")
        }.use { fake ->
            val server = PlexServer(account(fake.address), "secret-token", client)
            server.libraries()
            machine = null
            assertEquals(ServerStatus.Unreachable, server.check())
            machine = "another"
            assertThrows(ServerUnreachable::class.java) { server.libraries() }
            assertEquals(1, fake.asked.count { "x-plex-token" in it.headers })
        }
    }

    @Test
    fun asksAgainWhoIsThereAfterACheckFindsAnotherMachine() {
        var machine = "machine-1"
        FakeHttp { request ->
            if (request.path == "/identity") identity(machine) else container(""""size":0""")
        }.use { fake ->
            val server = PlexServer(account(fake.address), "secret-token", client)
            server.libraries()
            server.libraries()
            assertEquals(1, fake.requests.count { it.path == "/identity" })
            machine = "another"
            assertEquals(ServerStatus.Unreachable, server.check())
            assertThrows(ServerUnreachable::class.java) { server.libraries() }
            assertEquals(2, fake.asked.size)
        }
    }
}
