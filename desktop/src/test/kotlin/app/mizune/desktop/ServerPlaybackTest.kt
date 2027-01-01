package app.mizune.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import org.jetbrains.skia.Image
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.servers.ItemType
import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.Opening
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKind
import app.mizune.ui.AppTheme
import app.mizune.ui.studyReference
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.prefs.Preferences

private const val TOKEN = "made-up-token"
private const val TICKS = 10_000_000L
private val THUMBNAILS = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.MAGENTA)

/** A Jellyfin server with one show of two seasons; every episode is the same one-minute test video. */
private class FakePlayingJellyfin : AutoCloseable {
    class Request(val method: String, val path: String, val query: String?, val range: String?, val body: String)

    val requests = CopyOnWriteArrayList<Request>()
    /** Set to have the stream refused, in these words. */
    @Volatile var refusal: String? = null
    /** Where the server says the first episode was stopped, in seconds. */
    @Volatile var position = 0.0
    /** The codec of the only subtitle track, or null for the usual two text tracks. */
    @Volatile var pictureTrack: String? = null
    val pictureRequested = CountDownLatch(1)
    @Volatile var pictureGate = CountDownLatch(0)
    /** The test resource every episode streams. */
    @Volatile var file = "/episode.mkv"
    /** Whether the server has made preview sheets: six thumbnails, one every ten seconds, four to a sheet. */
    @Volatile var trickplay = false
    /** Sheets aren't sent until this opens. */
    @Volatile var sheetGate = CountDownLatch(0)
    private val video by lazy { javaClass.getResourceAsStream(file)!!.use { it.readBytes() } }
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { exchange -> runCatching { answer(exchange) }; exchange.close() }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"

    fun count(path: String) = requests.count { path in it.path }

    fun bodies(path: String) = requests.filter { it.path == path }.map { JSONObject(it.body) }

    fun episode(season: Int, number: Int) = JSONObject()
        .put("Id", "e$season$number").put("Type", "Episode").put("Name", "Episode s$season e$number")
        .put("SeriesId", "show").put("SeriesName", "Show Name").put("SeasonId", "s$season")
        .put("IndexNumber", number).put("ParentIndexNumber", season).put("RunTimeTicks", 60 * TICKS)
        .put("UserData", JSONObject().put("PlaybackPositionTicks", (if (season == 1 && number == 1) position else 0.0).toLong() * TICKS))

    private fun items(vararg items: JSONObject) = JSONObject().put("Items", JSONArray(items.toList())).put("TotalRecordCount", items.size)

    private fun sheets() = JSONObject().put("Width", 320).put("Height", 180).put("TileWidth", 2).put("TileHeight", 2)
        .put("ThumbnailCount", 6).put("Interval", 10_000).put("Bandwidth", 1)

    /** Sheet [index] of the previews, each thumbnail its own colour; the last has only its top row. */
    private fun sheet(index: Int): ByteArray {
        val rows = if (index == 0) 2 else 1
        val image = BufferedImage(640, 180 * rows, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            for (tile in 0 until 2 * rows) {
                color = THUMBNAILS[index * 4 + tile]
                fillRect(tile % 2 * 320, tile / 2 * 180, 320, 180)
            }
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val range = exchange.requestHeaders.getFirst("Range")
        val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
        requests += Request(exchange.requestMethod, path, exchange.requestURI.rawQuery, range, body)
        fun json(value: JSONObject) = send(exchange, 200, value.toString().toByteArray())
        // asked without the token, to see which server this is
        if (path == "/System/Info/Public") return json(JSONObject().put("Id", "server-1"))
        if (TOKEN !in exchange.requestHeaders.getFirst("Authorization").orEmpty()) return send(exchange, 401, ByteArray(0))
        when {
            path.startsWith("/Videos/") && path.endsWith("/stream") -> stream(exchange, range)
            path == "/Users/Me" -> json(JSONObject())
            path == "/UserViews" || path == "/UserItems/Resume" -> json(items())
            path.endsWith("/PlaybackInfo") -> json(playbackInfo())
            "/Subtitles/" in path -> send(exchange, 200, subtitles(path).toByteArray())
            path.startsWith("/Sessions/Playing") || path.startsWith("/UserPlayedItems/") -> send(exchange, 204, ByteArray(0))
            path == "/Shows/show/Seasons" -> json(
                items(
                    *(1..2).map { JSONObject().put("Id", "s$it").put("Type", "Season").put("Name", "Season $it").put("IndexNumber", it).put("SeriesId", "show") }
                        .toTypedArray(),
                ),
            )
            path == "/Shows/show/Episodes" -> {
                val season = exchange.requestURI.query.substringAfter("seasonId=s").take(1).toInt()
                json(items(episode(season, 1), episode(season, 2)))
            }
            "/Trickplay/" in path -> {
                sheetGate.await(30, TimeUnit.SECONDS)
                send(exchange, 200, sheet(path.substringAfterLast('/').removeSuffix(".jpg").toInt()))
            }
            path.startsWith("/Items/e") -> {
                val item = episode(path[8].digitToInt(), path[9].digitToInt())
                if (trickplay) item.put("Trickplay", JSONObject().put("source", JSONObject().put("320", sheets())))
                json(item)
            }
            else -> send(exchange, 404, ByteArray(0))
        }
    }

    private fun playbackInfo(): JSONObject {
        fun track(index: Int, language: String, codec: String) = JSONObject()
            .put("Type", "Subtitle").put("Index", index).put("Language", language).put("Codec", codec)
            .put("IsTextSubtitleStream", codec != "PGSSUB" && codec != "DVDSUB" && codec != "XSUB")
        val tracks = pictureTrack?.let { listOf(track(2, "jpn", it)) } ?: listOf(track(2, "jpn", "srt"), track(3, "eng", "ass"))
        val source = JSONObject().put("Id", "source").put("Container", "mkv").put("ETag", "v1")
            .put("RunTimeTicks", 60 * TICKS).put("MediaStreams", JSONArray(tracks))
        return JSONObject().put("MediaSources", JSONArray().put(source)).put("PlaySessionId", "play")
    }

    private fun subtitles(path: String) = if (path.endsWith(".ass")) {
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:00.00,0:01:00.00,Default,,0,0,0,,Today\n"
    } else {
        "1\n00:00:00,000 --> 00:01:00,000\n今日は勉強\n"
    }

    private fun stream(exchange: HttpExchange, range: String?) {
        refusal?.let { return send(exchange, 403, JSONObject().put("message", it).toString().toByteArray()) }
        // Hold the index read without blocking the opening probe or mpv's open-ended requests.
        if (pictureTrack != null && range != null && range != "bytes=0-0" && !range.endsWith("-")) {
            pictureRequested.countDown()
            pictureGate.await(20, TimeUnit.SECONDS)
        }
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        val bounds = range?.removePrefix("bytes=")?.split('-') ?: return send(exchange, 200, video)
        val from = bounds[0].toInt()
        val to = bounds.getOrNull(1)?.toIntOrNull() ?: (video.size - 1)
        exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${video.size}")
        send(exchange, 206, video.copyOfRange(from, to + 1))
    }

    private fun send(exchange: HttpExchange, status: Int, bytes: ByteArray) {
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
    }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }
}

/** A media server's video in the player: the real client and proxy against a fake Jellyfin. */
@OptIn(ExperimentalTestApi::class)
class ServerPlaybackTest {
    private val dir = Files.createTempDirectory("mizune-playback").toFile()
    private val node = "app/${dir.name}"
    private val fake = FakePlayingJellyfin()
    private val account = ServerAccount("one", ServerKind.Jellyfin, "Home server", "server-1", listOf(fake.url), "user-1", "aki")
    private val app: DesktopApp

    init {
        val settings = Settings(node).apply {
            updatePlayerTutorialSeen(true)
            updateAnkiEnabled(false)
            updateAnkiUrl("http://127.0.0.1:1")
        }
        app = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), settings, MemoryServerSecrets())
        app.servers.add(account, TOKEN)
    }

    private val episode = ServerVideo(
        account,
        ServerItem("e11", ItemType.Episode, "Episode s1 e1", seriesId = "show", seriesName = "Show Name", episodeIndex = 1, seasonIndex = 1, runtime = 60.0),
    )

    @After
    fun tidy() {
        app.close()
        fake.close()
        Preferences.userRoot().node(node).removeNode()
        dir.deleteRecursively()
        // nothing ever asked with the token in an address
        assertFalse(fake.requests.any { TOKEN in it.path || TOKEN in it.query.orEmpty() })
    }

    private fun needsMpv() = assumeTrue("no libmpv here", runCatching { MpvLib.INSTANCE }.isSuccess)

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        fail("timed out waiting for $what")
    }

    private fun withSession(block: (PlayerSession) -> Unit) {
        needsMpv()
        val player = MpvPlayer()
        player.property("ao", "null")
        val session = app.session(player, episode)
        try {
            block(session)
        } finally {
            session.close()
            player.destroy()
        }
    }

    /** Asks for the picture at [at] seconds as the seek bar would, and gives the colour in its middle. */
    private fun PlayerSession.colourAt(at: Double): Color {
        val step = previews.stepOf(at, duration.value)
        previews.request(step, duration.value, 384)
        waitFor("the picture at $at") { previews.cached(step) != null }
        val image = previews.cached(step)!!
        assertEquals(320 to 180, image.width to image.height)
        val pixel = image.toPixelMap()[160, 90]
        fun channel(value: Float) = if (value > 0.5f) 255 else 0
        return Color(channel(pixel.red), channel(pixel.green), channel(pixel.blue))
    }

    @Test(timeout = 60_000)
    fun theSeekBarShowsTheServersPreviews() {
        fake.trickplay = true
        withSession { session ->
            waitFor("the stream") { session.duration.value > 50 }
            assertTrue(session.previews.source is ServerPreviewSource)
            // nothing is asked for until the seek bar is pointed at
            assertEquals(0, fake.count("/Trickplay/"))
            assertEquals(Color.RED, session.colourAt(2.0))
            assertEquals(Color.BLUE, session.colourAt(25.0))
            assertEquals(Color.YELLOW, session.colourAt(35.0))
            // the second sheet, which is only part full
            assertEquals(Color.CYAN, session.colourAt(45.0))
            assertEquals(Color.MAGENTA, session.colourAt(59.0))
            assertEquals(listOf("/Videos/e11/Trickplay/320/0.jpg", "/Videos/e11/Trickplay/320/1.jpg"), fake.requests.map { it.path }.filter { "/Trickplay/" in it })
            assertFalse("no mpv is opened on a server's video", session.previews.isOpen)
        }
    }

    @Test(timeout = 60_000)
    fun pointingAtTheSeekBarShowsAPreview() {
        fake.trickplay = true
        withSession { session ->
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, PlayerKeys(), {}, {}) } }
                waitUntil(timeoutMillis = 20_000) { session.duration.value > 50 && !session.paused.value }
                // the controls stay up while paused
                session.pause()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Seek").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription("Seek").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 10_000) { session.previews.made > 0 }
                waitForIdle()
                System.getenv("MIZUNE_TEST_SHOT")?.let { path ->
                    val shot = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
                    File(path).writeBytes(Image.makeFromBitmap(shot).encodeToData()!!.bytes)
                }
            }
        }
    }

    @Test(timeout = 60_000)
    fun aSlowPreviewDoesNotHoldUpPlayback() {
        fake.trickplay = true
        fake.sheetGate = CountDownLatch(1)
        withSession { session ->
            waitFor("the stream") { session.duration.value > 50 }
            session.start(play = true)
            waitFor("playback") { !session.paused.value }
            val asked = System.currentTimeMillis()
            session.previews.request(0, session.duration.value, 384)
            assertTrue(System.currentTimeMillis() - asked < 1_000)
            waitFor("the sheet to be asked for") { fake.count("/Trickplay/") == 1 }
            val from = session.position.value
            waitFor("playback to go on") { session.position.value > from + 0.5 }
            session.seekTo(30.0)
            waitFor("a seek") { session.position.value >= 29.0 }
            assertTrue(session.previews.isMaking)
            fake.sheetGate.countDown()
            waitFor("the picture") { session.previews.cached(0) != null }
        }
    }

    private fun seconds(report: JSONObject) = report.getLong("PositionTicks").toDouble() / TICKS

    @Test(timeout = 90_000)
    fun playsThroughTheProxyAndTellsTheServer() {
        fake.position = 10.0
        withSession { session ->
            waitFor("the stream") { session.opening.value is Opening.Ready && session.duration.value > 50 }
            val source = (session.opening.value as Opening.Ready).source
            assertTrue(source, source.startsWith("http://127.0.0.1:") && !source.startsWith(fake.url))
            waitFor("the server's position") { session.position.value >= 9.0 }
            assertTrue(fake.requests.any { it.path.endsWith("/stream") && it.range != null })

            // this server has made no previews, and none are made from its video
            session.previews.request(0, session.duration.value, 192)
            waitFor("the answer") { !session.previews.isMaking }
            assertEquals(null, session.previews.cached(0))
            assertFalse(session.previews.isOpen)
            assertEquals(0, fake.count("/Trickplay/"))

            session.start(play = true)
            waitFor("the start report") { fake.count("/Sessions/Playing") > 0 }
            assertEquals(10.0, seconds(fake.bodies("/Sessions/Playing").single()), 0.5)
            waitFor("playback") { !session.paused.value }
            // long enough not to count as a look
            session.seekTo(20.0)
            waitFor("a report after the seek") {
                fake.bodies("/Sessions/Playing/Progress").any { seconds(it) >= 19.0 }
            }
            session.pause()
            waitFor("a report of the pause") { fake.bodies("/Sessions/Playing/Progress").any { it.getBoolean("IsPaused") } }
            // a quarter of the video, after which a sitting is more than a look
            Thread.sleep(16_000)
            session.close()
            waitFor("the stop report") { fake.count("/Sessions/Playing/Stopped") == 1 }
            val stopped = seconds(fake.bodies("/Sessions/Playing/Stopped").single())
            assertEquals(app.settings.position(episode.key), stopped, 0.5)
            assertTrue("$stopped", stopped >= 19.0)
            assertEquals(episode.key, app.settings.recent.first())
        }
    }

    @Test(timeout = 60_000)
    fun aQuickLookLeavesTheServersPlaceAlone() {
        fake.position = 10.0
        withSession { session ->
            waitFor("the stream") { session.duration.value > 50 }
            session.start(play = false)
            session.seekTo(25.0)
            session.close()
            waitFor("the stop report") { fake.count("/Sessions/Playing/Stopped") == 1 }
            assertEquals(10.0, seconds(fake.bodies("/Sessions/Playing/Stopped").single()), 0.01)
            assertEquals(0.0, app.settings.position(episode.key), 0.0)
        }
    }

    @Test(timeout = 60_000)
    fun watchingToTheEndMarksItWatched() = withSession { session ->
        waitFor("the stream") { session.duration.value > 50 }
        session.start(play = true)
        waitFor("playback") { !session.paused.value }
        // past a quarter of the sitting's length is what keeps a place, so wait it out
        Thread.sleep(16_000)
        // told every so often while it plays
        assertTrue(fake.bodies("/Sessions/Playing/Progress").any { !it.getBoolean("IsPaused") })
        session.seekTo(55.0)
        waitFor("the end") { session.position.value >= 54.0 }
        session.pause()
        waitFor("the server to hear") { fake.requests.any { it.method == "POST" && it.path == "/UserPlayedItems/e11" } }
        assertTrue(app.settings.watched(episode.key))
    }

    @Test
    fun theLaterPlaceWins() {
        val settings = app.settings
        assertEquals(40.0, settings.startPosition(episode.key, 40.0, played = false), 0.0)
        assertEquals(0.0, settings.startPosition(episode.key, 40.0, played = true), 0.0)
        settings.savePosition(episode.key, 50.0, 1440.0)
        assertEquals(50.0, settings.startPosition(episode.key, 40.0, played = false), 0.0)
        assertEquals(50.0, settings.startPosition(episode.key, 40.0, played = true), 0.0)
        assertEquals(60.0, settings.startPosition(episode.key, 60.0, played = false), 0.0)
    }

    @Test(timeout = 60_000)
    fun addingSubtitlesKeepsTheRefusalInFullLookup() = refusalWithSubtitles(simple = false)

    @Test(timeout = 60_000)
    fun addingSubtitlesKeepsTheRefusalInSimpleLookup() = refusalWithSubtitles(simple = true)

    private fun refusalWithSubtitles(simple: Boolean) {
        app.settings.updateSimpleLookup(simple)
        fake.refusal = "Remote playback isn't allowed"
        val message = "Home server wouldn't play this video: Remote playback isn't allowed"
        withSession { session ->
            runDesktopComposeUiTest(width = 1440, height = 860) {
                val keys = PlayerKeys()
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(message).assertIsDisplayed()
                onNodeWithText("Reading subtitles…").assertDoesNotExist()
                onNodeWithText(NO_SUBTITLES).assertDoesNotExist()

                val srt = "1\n00:00:00,000 --> 00:00:59,000\nこんにちは。\n"
                val track = app.subtitleSources.choose(session.timingKey, "Lesson.ja.srt", srt.toByteArray())!!
                runOnIdle { session.addChosen(track) }
                assertEquals(track.name, session.primary.value?.name)
                onNodeWithText(message).assertIsDisplayed()

                runOnIdle { app.settings.updatePanelHidden(true) }
                onNodeWithText(message).assertIsDisplayed()
            }
            assertEquals(null, session.player.propertyString("path"))
            assertEquals(0, fake.count("/Sessions/"))
        }
    }

    @Test(timeout = 60_000)
    fun theScreenShowsTheServersSubtitles() = withSession { session ->
        runDesktopComposeUiTest(width = 1440, height = 860) {
            setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, PlayerKeys(), {}, {}) } }
            waitUntil(timeoutMillis = 20_000) { onAllNodesWithText("今日は勉強", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        assertEquals("ja", app.settings.targetLanguage)
        assertTrue(session.primary.value!!.cues.single().text == "今日は勉強")
        assertEquals("Today", session.secondary.value!!.cues.single().text)
    }

    @Test(timeout = 60_000)
    fun thePictureDownloadPromptHoldsPlaybackUntilDismissed() {
        fake.file = "/pictures.mkv"
        fake.pictureTrack = "PGSSUB"
        fake.pictureGate = CountDownLatch(1)
        withSession { session ->
            runDesktopComposeUiTest(width = 1440, height = 860) {
                val keys = PlayerKeys()
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { fake.pictureRequested.count == 0L && !session.paused.value }
                fake.pictureGate.countDown()
                waitUntil(timeoutMillis = 15_000) {
                    session.paused.value && onAllNodesWithText("Picture subtitles").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Close").performClick()
                waitUntil(timeoutMillis = 5_000) { !session.paused.value }
            }
        }
    }

    @Test(timeout = 60_000)
    fun aModelPromptBeforeStartupHonoursPlaybackAndPauseRequests() = withSession { session ->
        waitFor("video") { session.duration.value > 0 }
        session.choosingModels(true)
        session.start(play = true)
        assertEquals("yes", session.player.propertyString("pause"))
        session.choosingModels(false)
        waitFor("playback") { !session.paused.value }
        session.pause()
        waitFor("paused") { session.paused.value }
        session.choosingModels(true)
        session.choosingModels(false)
        assertEquals("yes", session.player.propertyString("pause"))
    }

    @Test(timeout = 60_000)
    fun latePictureTracksKeepTheChosenFileAndItsTiming() {
        testModels(app.dataDir, "jpn")
        fake.file = "/pictures.mkv"
        fake.pictureTrack = "PGSSUB"
        fake.pictureGate = CountDownLatch(1)
        val old = "1\n00:00:00,000 --> 00:00:02,000\nHello.\n"
        val saved = app.subtitleSources.choose(episode.key, "Lesson.en.srt", old.toByteArray())!!
        withSession { session ->
            runDesktopComposeUiTest(width = 1440, height = 860) {
                val keys = PlayerKeys()
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 10_000) { fake.pictureRequested.count == 0L }
                assertEquals(listOf(saved.name), session.chosen.value)
                runOnIdle { session.removeChosen(saved.name) }
                app.subtitleSources.unchoose(session.timingKey, saved.name)

                val srt = "1\n00:00:01,000 --> 00:00:02,000\nこんにちは。\n\n" +
                    "2\n00:00:05,000 --> 00:00:06,000\n元気？\n\n3\n00:00:12,000 --> 00:00:13,000\nはい。\n"
                val track = app.subtitleSources.choose(session.timingKey, "Lesson.ja.srt", srt.toByteArray())!!
                val later = track.copy(cues = track.cues.map { it.copy(start = it.start + 2, end = it.end + 2) })
                app.subtitleSources.lineUp(session.timingKey, track) { studyReference(later) }
                val timed = runOnIdle { session.addChosen(track) }
                assertEquals(later, session.primary.value)
                val repeated = runOnIdle { session.retime(timed) }
                fake.pictureGate.countDown()
                waitUntil(timeoutMillis = 15_000) { app.ocrModels.status.value.isNotEmpty() }
                assertEquals(later, session.primary.value)
                assertSame(timed, repeated)
                assertSame(track, session.original(timed))
                assertEquals(listOf(track.name), session.chosen.value)
                assertSame(session.primary.value, session.tracks.value.single { it.name == track.name })
                assertFalse(session.tracks.value.any { it.name == saved.name })
                runOnIdle { session.seekTo(3.5) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("こんにちは。").fetchSemanticsNodes().isNotEmpty() }
                // No reader is needed while the added file supplies Japanese.
                assertFalse(session.tracks.value.any { it.pictures != null })
                runOnIdle { session.removeChosen(track.name) }
                waitUntil(timeoutMillis = 15_000) { session.tracks.value.any { it.pictures != null } }
                if (runCatching { TesseractLib.INSTANCE }.isSuccess) {
                    val lines = session.tracks.value.firstNotNullOf { it.pictures }
                    lines.want(0, ahead = 0)
                    waitUntil(timeoutMillis = 10_000) { lines.readCount > 0 }
                }
            }
        }
    }

    @Test
    fun subtitlesAreAskedForOnce() {
        val first = app.loadSubtitles(episode)
        assertEquals(2, first.size)
        assertEquals(2, fake.count("/Subtitles/"))
        assertEquals(first, app.loadSubtitles(episode))
        assertEquals(2, fake.count("/Subtitles/"))
        assertEquals(listOf(episode.key, "v1", "embedded-mp4"), app.subtitleIdentities(episode))
        assertEquals(2, fake.count("/Subtitles/"))
        // one look in the file, which has no subtitle tracks, before the server is asked
        assertEquals(1, fake.count("/stream"))
    }

    /** `pictures.mkv`, from `mkvmerge.mkv`'s sources (see core's CuedSubtitlesTest): video, English SRT, Japanese PGS. */
    @Test(timeout = 60_000)
    fun picturesAreTimedFromTheStreamAndFetchedAsTheirLinesAreAskedFor() {
        testModels(app.dataDir, "jpn")
        fake.pictureTrack = "PGSSUB"
        fake.file = "/pictures.mkv"
        val playback = app.serverPlayback(episode)
        val text = app.loadSubtitles(episode, playback)
        assertEquals(emptyList<Any>(), text)
        assertEquals(null, app.pictureSubtitleNote(playback, text))
        val track = app.openPictureTracks(episode, text, playback).single()
        assertEquals(6, track.cues.size)
        assertEquals(2.0, track.cues.first().start, 0.01)
        assertEquals(0, fake.count("/Subtitles/"))
        val timing = fake.count("/stream")
        assertTrue("$timing", timing in 1..20)

        // the same file again needs nothing from the server
        app.openPictureTracks(episode, text, playback)
        assertEquals(timing, fake.count("/stream"))

        val lines = track.pictures!!
        assumeTrue(
            "no Tesseract here",
            runCatching { TesseractRecognizer(app.ocrModels.directory, "jpn").close() }.isSuccess,
        )
        lines.start()
        lines.want(2, ahead = 1)
        waitFor("two lines") { lines.readCount == 2 }
        Thread.sleep(300)
        assertEquals("a request a line", timing + 2, fake.count("/stream"))
        lines.close()
    }

    @Test
    fun otherPictureSubtitlesAreSaidToBeUnreadable() {
        fake.pictureTrack = "XSUB"
        val playback = app.serverPlayback(episode)
        assertEquals(
            "Mizune can only read picture subtitles that are PGS, VobSub or DVB tracks inside the video.",
            app.pictureSubtitleNote(playback, emptyList()),
        )
        assertEquals(emptyList<Any>(), app.openPictureTracks(episode, emptyList(), playback))
        assertEquals(0, fake.count("/stream"))
    }

    @Test(timeout = 60_000)
    fun theKnownWordShareReadsSubtitlesAlone() = runDesktopComposeUiTest {
        app.serverLibrary.loadHome(account)
        app.servers.check()
        setContent { rememberComprehension(app, setOf("今日"), episode) }
        waitUntil(timeoutMillis = 20_000) { fake.count("/Subtitles/") == 2 }
        // one look in the file, which has no subtitle tracks, before the server is asked
        assertEquals(1, fake.count("/stream"))
    }

    @Test
    fun theNextEpisodeCrossesIntoTheNextSeason() {
        app.servers.check()
        fun after(video: Video) = (nextVideo(app, video) as ServerVideo?)?.item?.id
        fun episode(season: Int, number: Int) = ServerVideo(
            account,
            ServerItem("e$season$number", ItemType.Episode, "", seriesId = "show", seriesName = "Show Name", episodeIndex = number, seasonIndex = season),
        )
        assertEquals("e12", after(episode(1, 1)))
        assertEquals("e21", after(episode(1, 2)))
        assertEquals(null, after(episode(2, 2)))
        assertEquals(null, after(ServerVideo(account, ServerItem("film", ItemType.Film, "Lighthouse"))))
    }

    @Test(timeout = 90_000)
    fun aCardsClipIsCutFromTheProxy() {
        needsMpv()
        val stream = serverStream(app, episode)
        val source = (stream.open() as Opening.Ready).source
        val out = File(dir, "clip.ogg")
        assertTrue(VideoClips.audioClip(source, 30.0, 32.0, null, out))
        assertTrue(out.readBytes().take(4).toByteArray().toString(Charsets.ISO_8859_1) == "OggS")
        assertTrue("${out.length()} bytes", out.length() in 500..20_000)
        stream.release()
    }
}
