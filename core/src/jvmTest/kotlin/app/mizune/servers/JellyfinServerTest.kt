package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import app.mizune.subs.SubtitleFiles
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinServerTest {
    private val client = ClientInfo("1.2", "Test laptop", "device-1")

    private fun account(vararg addresses: String) =
        ServerAccount("local-1", ServerKind.Jellyfin, "Home server", "server-1", addresses.toList(), "user-1", "sample")

    private fun withServer(handle: (FakeHttp.Request) -> Reply, test: (JellyfinServer, FakeHttp) -> Unit) {
        FakeHttp(handle).use { fake -> test(JellyfinServer(account(fake.address), "secret-token", client), fake) }
    }

    private val playbackInfo = """
        {"PlaySessionId":"play-1","MediaSources":[{"Id":"source-1","Container":"mkv","RunTimeTicks":14400000000,"ETag":"v1",
         "MediaStreams":[
          {"Type":"Video","Index":0,"Codec":"h264"},
          {"Type":"Subtitle","Index":2,"Codec":"ass","Language":"jpn","Title":"Full v1.5","IsExternal":false,"IsTextSubtitleStream":true,"IsDefault":true},
          {"Type":"Subtitle","Index":3,"Codec":"PGSSUB","Language":"eng","IsExternal":false,"IsTextSubtitleStream":false,"IsDefault":false},
          {"Type":"Subtitle","Index":4,"Codec":"subrip","Language":"eng","IsExternal":true,"IsTextSubtitleStream":true,
           "DeliveryUrl":"/Videos/e1/source-1/Subtitles/4/0/Stream.srt?api_key=secret-token"},
          {"Type":"Subtitle","Index":5,"Codec":"subrip","IsExternal":true,"IsTextSubtitleStream":true,"DeliveryUrl":"https://elsewhere.test/a.srt"}
        ]}]}
    """

    private fun playing(request: FakeHttp.Request): Reply = when {
        request.path.endsWith("/PlaybackInfo") -> Reply(playbackInfo)
        request.path.endsWith("/Stream.ass") -> Reply(
            200,
            "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,こんにちは\n".toByteArray(),
        )
        request.path.endsWith("/Stream.srt") -> Reply(200, "1\n00:00:01,000 --> 00:00:02,000\nHello\n".toByteArray())
        else -> Reply(204)
    }

    @Test
    fun listsTheLibrariesThatHoldVideos() = withServer({
        Reply("""{"Items":[
            {"Id":"v1","Name":"Shows","Type":"CollectionFolder","CollectionType":"tvshows","ImageTags":{"Primary":"t1"}},
            {"Id":"v2","Name":"Songs","Type":"CollectionFolder","CollectionType":"music"},
            {"Id":"v3","Name":"Mixed","Type":"CollectionFolder"}],"TotalRecordCount":3}""")
    }) { server, fake ->
        val libraries = server.libraries()
        assertEquals(listOf("Shows", "Mixed"), libraries.map { it.name })
        assertEquals(ItemType.Show, libraries[0].holds)
        assertTrue(libraries[0].hasImage)
        assertEquals("/UserViews", fake.requests[0].path)
        assertEquals("userId=user-1", fake.requests[0].query)
    }

    @Test
    fun sendsOnlyTheMediaBrowserHeader() = withServer({ Reply("""{"Items":[]}""") }) { server, fake ->
        server.libraries()
        val request = fake.requests.single()
        assertEquals(
            "MediaBrowser Client=\"Mizune\", Device=\"Test%20laptop\", DeviceId=\"device-1\", Version=\"1.2\", Token=\"secret-token\"",
            request.headers["authorization"],
        )
        assertTrue(request.headers.keys.none { it.startsWith("x-emby") || it.startsWith("x-mediabrowser") })
        assertFalse(request.query.lowercase().contains("api"))
    }

    @Test
    fun readsEveryPage() {
        val count = 450
        withServer({ request ->
            val query = request.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            val start = query.getValue("startIndex").toInt()
            val items = (start until minOf(start + query.getValue("limit").toInt(), count))
                .joinToString(",") { """{"Id":"s$it","Name":"Show $it","Type":"Series"}""" }
            Reply("""{"Items":[$items],"TotalRecordCount":$count,"StartIndex":$start}""")
        }) { server, fake ->
            val shows = server.children(ServerItem("v1", ItemType.Folder, "Shows", holds = ItemType.Show))
            assertEquals(count, shows.size)
            assertEquals("s449", shows.last().id)
            assertEquals(3, fake.requests.size)
            assertTrue(fake.requests[0].query.contains("parentId=v1"))
            assertTrue(fake.requests[0].query.contains("includeItemTypes=Series"))
        }
    }

    @Test
    fun readsSeasonsAndEpisodes() = withServer({ request ->
        when (request.path) {
            "/Shows/show-1/Seasons" -> Reply("""{"Items":[{"Id":"season-1","Name":"Season 1","Type":"Season",
                "SeriesId":"show-1","SeriesName":"Show Name","IndexNumber":1}],"TotalRecordCount":1}""")
            "/Shows/show-1/Episodes" -> Reply("""{"Items":[
                {"Id":"e1","Name":"Episode One","Type":"Episode","SeriesId":"show-1","SeriesName":"Show Name",
                 "SeasonId":"season-1","SeasonName":"Season 1","IndexNumber":1,"ParentIndexNumber":1,
                 "RunTimeTicks":14400000000,"ProductionYear":2020,"ImageTags":{"Primary":"tag"},
                 "UserData":{"PlaybackPositionTicks":905000000,"Played":false}},
                {"Id":"e2","Name":"Episode Two","Type":"Episode","LocationType":"Virtual"}],"TotalRecordCount":2}""")
            else -> Reply(404)
        }
    }) { server, fake ->
        val season = server.children(ServerItem("show-1", ItemType.Show, "Show Name")).single()
        assertEquals(1, season.seasonIndex)
        val episode = server.children(season).single()
        assertEquals(
            ServerItem(
                "e1", ItemType.Episode, "Episode One", "show-1", "Show Name", "season-1", "Season 1",
                episodeIndex = 1, seasonIndex = 1, runtime = 1440.0, position = 90.5, imageTag = "tag", year = 2020,
            ),
            episode,
        )
        assertTrue(fake.requests.last().query.contains("seasonId=season-1"))
    }

    @Test
    fun readsSingleItemsResumeAndNextUp() = withServer({ request ->
        val film = """{"Id":"f1","Name":"A Film","Type":"Movie","UserData":{"Played":true}}"""
        if (request.path == "/Items/f1") Reply(film) else Reply("""{"Items":[$film]}""")
    }) { server, fake ->
        assertTrue(server.item("f1").played)
        assertEquals(listOf("f1"), server.resume().map { it.id })
        assertEquals("f1", server.nextUp("show-1")?.id)
        assertEquals(listOf("/Items/f1", "/UserItems/Resume", "/Shows/NextUp"), fake.requests.map { it.path })
    }

    @Test
    fun readsPlaybackInfo() = withServer(::playing) { server, fake ->
        val playback = server.playback("e1")
        assertEquals("POST", fake.requests[0].method)
        assertEquals("/Items/e1/PlaybackInfo", fake.requests[0].path)
        assertEquals("${fake.address}/Videos/e1/stream?static=true&mediaSourceId=source-1", playback.url)
        assertTrue(playback.headers.getValue("Authorization").contains("Token=\"secret-token\""))
        assertEquals("mkv", playback.container)
        assertEquals(1440.0, playback.duration!!, 0.0)
        assertEquals("play-1", playback.playSessionId)
        assertEquals("v1", playback.version)
        assertEquals(listOf(2, 3, 4, 5), playback.subtitles.map { it.index })
        assertEquals(listOf(false, true, false, false), playback.subtitles.map { it.picture })
        assertEquals(listOf(false, false, true, true), playback.subtitles.map { it.external })
        assertEquals(listOf(true, false, false, false), playback.subtitles.map { it.default })
        assertNull(playback.subtitles[3].path)
    }

    @Test
    fun fetchesSubtitleTextThatParses() = withServer(::playing) { server, fake ->
        val playback = server.playback("e1")
        val (ass, pgs, external, elsewhere) = playback.subtitles

        val text = server.subtitleText(playback, ass)!!
        assertEquals("/Videos/e1/source-1/Subtitles/2/0/Stream.ass", fake.requests.last().path)
        val track = SubtitleFiles.parseSidecar(text.fileName, text.text)!!
        assertEquals("jpn", track.language)
        assertEquals("こんにちは", track.cues.single().text)

        assertNull(server.subtitleText(playback, pgs))

        assertEquals("eng", SubtitleFiles.parseSidecar(server.subtitleText(playback, external)!!.fileName, "1\n00:00:01,000 --> 00:00:02,000\nHi\n")!!.language)
        assertEquals("", fake.requests.last().query)

        val untagged = server.subtitleText(playback, elsewhere)!!
        assertEquals("/Videos/e1/source-1/Subtitles/5/0/Stream.srt", fake.requests.last().path)
        assertNull(SubtitleFiles.parseSidecar(untagged.fileName, untagged.text)!!.language)
    }

    @Test
    fun reportsProgressInTicks() = withServer(::playing) { server, fake ->
        val playback = server.playback("e1")
        server.reportStart(playback, 0.0)
        server.reportProgress(playback, 90.5, paused = true)
        server.reportStopped(playback, 100.0)
        val reports = fake.requests.drop(1)
        assertEquals(
            listOf("/Sessions/Playing", "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped"),
            reports.map { it.path },
        )
        val progress = JSONObject(reports[1].body)
        assertEquals("e1", progress.getString("ItemId"))
        assertEquals("source-1", progress.getString("MediaSourceId"))
        assertEquals("play-1", progress.getString("PlaySessionId"))
        assertEquals("DirectPlay", progress.getString("PlayMethod"))
        assertEquals(905_000_000L, progress.getLong("PositionTicks"))
        assertTrue(progress.getBoolean("IsPaused"))
        assertEquals(1_000_000_000L, JSONObject(reports[2].body).getLong("PositionTicks"))
    }

    @Test
    fun marksPlayedAndUnplayedAndSignsOut() = withServer({ Reply(204) }) { server, fake ->
        server.setPlayed("e1", true)
        server.setPlayed("e1", false)
        server.signOut()
        assertEquals(
            listOf("POST /UserPlayedItems/e1", "DELETE /UserPlayedItems/e1", "POST /Sessions/Logout"),
            fake.requests.map { "${it.method} ${it.path}" },
        )
    }

    @Test
    fun fetchesImages() = withServer({ request ->
        if (request.path == "/Items/e1/Images/Primary") Reply(200, byteArrayOf(1, 2, 3)) else Reply(404)
    }) { server, fake ->
        assertArrayEquals(byteArrayOf(1, 2, 3), server.image("e1", 400))
        assertEquals("maxWidth=400", fake.requests.last().query)
        assertNull(server.image("e2", 400))
    }

    @Test
    fun mapsRefusalsAndFailures() {
        for (status in listOf(401, 403)) {
            withServer({ Reply(status) }) { server, _ ->
                assertThrows(ServerSignedOut::class.java) { server.libraries() }
                assertEquals(ServerStatus.SignedOut, server.check())
                server.signOut()
            }
        }
        withServer({ Reply("""{"title":"Something broke"}""", 500) }) { server, _ ->
            assertEquals("Something broke", assertThrows(ServerError::class.java) { server.libraries() }.message)
        }
        withServer({ Reply("{}") }) { server, _ -> assertEquals(ServerStatus.Ok, server.check()) }
        val dead = JellyfinServer(account(FakeHttp.deadAddress()), "secret-token", client)
        assertThrows(ServerUnreachable::class.java) { dead.libraries() }
        assertEquals(ServerStatus.Unreachable, dead.check())
    }

    @Test
    fun usesTheNextAddressWhenOneDoesntAnswer() {
        FakeHttp(::playing).use { fake ->
            val server = JellyfinServer(account(FakeHttp.deadAddress(), fake.address), "secret-token", client)
            assertTrue(server.playback("e1").url.startsWith(fake.address))
        }
    }

    @Test
    fun roundTripsAccountsAndMakesKeys() {
        val account = account("http://nas:8096", "https://example.test")
        assertEquals(account, ServerAccount.fromJson(JSONObject(account.toJson().toString())))
        assertEquals("jellyfin:server-1/e1", ServerKeys.of(account, "e1"))
        assertEquals("plex:machine/42", ServerKeys.plex("machine", "42"))
    }
}
