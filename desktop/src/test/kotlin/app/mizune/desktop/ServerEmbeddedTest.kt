package app.mizune.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.servers.ItemType
import app.mizune.servers.MediaServer
import app.mizune.servers.Playback
import app.mizune.servers.RemoteSubtitle
import app.mizune.servers.ServerSubtitles
import app.mizune.servers.SubtitleText
import app.mizune.subs.EmbeddedSubtitleCache
import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKind
import app.mizune.servers.SubtitleProblem
import app.mizune.ui.AppTheme
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.prefs.Preferences

private const val TOKEN = "made-up-plex-token"

/** A Plex server with one film: [file] and the subtitle streams in [streams]. */
private class FakePlayingPlex : AutoCloseable {
    class Request(val path: String, val query: String?, val range: String?)

    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var file = "/pictures.mkv"
    @Volatile var container = "mkv"
    /** Part of the file's address, which changes when the file does. */
    @Volatile var partVersion = "2"
    /** Stream index, codec and language of each subtitle track. */
    @Volatile var streams = listOf(Triple(1, "srt", "eng"), Triple(2, "pgs", "jpn"))
    /** How the file is answered when asked for a part: "part", "whole" or "error". */
    @Volatile var ranges = "part"
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { exchange -> runCatching { answer(exchange) }; exchange.close() }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}"

    /** Requests for parts of the file itself, leaving out the player's check that it can be played. */
    val reads get() = requests.filter { it.path.startsWith("/library/parts/") && it.range != "bytes=0-0" }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val range = exchange.requestHeaders.getFirst("Range")
        requests += Request(path, exchange.requestURI.rawQuery, range)
        fun send(status: Int, bytes: ByteArray) {
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
        }
        fun json(container: JSONObject) = send(200, JSONObject().put("MediaContainer", container).toString().toByteArray())
        if (path == "/identity") return json(JSONObject().put("machineIdentifier", "machine-1"))
        if (exchange.requestHeaders.getFirst("X-Plex-Token") != TOKEN) return send(401, ByteArray(0))
        when {
            path == "/library/metadata/7" -> json(JSONObject().put("Metadata", JSONArray().put(item())))
            path.startsWith("/library/parts/") -> {
                val video = javaClass.getResourceAsStream(file)!!.use { it.readBytes() }
                // the player's own check is answered properly, so that only the subtitle reads fail
                val how = if (range == "bytes=0-0") "part" else ranges
                if (how == "error") return send(500, ByteArray(0))
                val bounds = range?.removePrefix("bytes=")?.split('-')
                if (bounds == null || how == "whole") return send(200, video)
                val from = bounds[0].toInt()
                val to = minOf(bounds.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE, video.size - 1)
                exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${video.size}")
                send(206, video.copyOfRange(from, to + 1))
            }
            path == "/library/sections" || path == "/hubs/continueWatching" || path == "/:/timeline" -> json(JSONObject())
            else -> send(404, ByteArray(0))
        }
    }

    private fun item(): JSONObject {
        val subtitles = streams.map { (index, codec, language) ->
            JSONObject().put("streamType", 3).put("index", index).put("codec", codec).put("languageCode", language)
        }
        val part = JSONObject().put("id", 1).put("key", "/library/parts/1/$partVersion/file.mkv").put("container", container)
            .put("Stream", JSONArray(subtitles))
        return JSONObject().put("ratingKey", "7").put("type", "movie").put("title", "Lighthouse on Wednesday")
            .put("Media", JSONArray().put(JSONObject().put("Part", JSONArray().put(part))))
    }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }
}

/** Subtitles read out of a video on a Plex server, and what's said when they can't be. */
@OptIn(ExperimentalTestApi::class)
class ServerEmbeddedTest {
    private val node = "app/mizune-test-server-embedded"
    private val dir = Files.createTempDirectory("mizune-embedded").toFile()
    private val fake = FakePlayingPlex()
    private val account = ServerAccount("plex", ServerKind.Plex, "Living room", "machine-1", listOf(fake.url), "7", "aki")
    private val app: DesktopApp
    private val film = ServerVideo(account, ServerItem("7", ItemType.Film, "Lighthouse on Wednesday", runtime = 30.0))

    init {
        Preferences.userRoot().node(node).removeNode()
        val settings = Settings(node).apply {
            updatePlayerTutorialSeen(true)
            updateAnkiEnabled(false)
            updateAnkiUrl("http://127.0.0.1:1")
            updatePeekLanguage("en")
        }
        app = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), settings, MemoryServerSecrets())
        app.servers.add(account, TOKEN)
    }

    @After
    fun tidy() {
        app.close()
        fake.close()
        Preferences.userRoot().node(node).removeNode()
        dir.deleteRecursively()
        assertFalse(fake.requests.any { TOKEN in it.path || TOKEN in it.query.orEmpty() })
    }

    @Test
    fun textAndPictureTimingAreReadFromTheFileOnce() {
        val playback = app.serverPlayback(film)
        val text = app.loadSubtitles(film, playback)
        assertEquals("en", app.settings.peekLanguage)
        assertEquals(listOf("Study today", "Tomorrow is off"), text.single().cues.take(2).map { it.text })
        val afterText = fake.reads.size
        assertTrue("$afterText", afterText in 1..12)
        val pictures = app.openPictureTracks(film, text, playback).single()
        assertEquals(6, pictures.cues.size)
        val reads = fake.reads.size
        assertTrue(fake.reads.all { request ->
            val (from, to) = request.range!!.removePrefix("bytes=").split('-').map(String::toLong)
            to - from < 32 * 1024
        })

        assertEquals(text, app.loadSubtitles(film, playback))
        assertEquals(6, app.openPictureTracks(film, text, playback).single().cues.size)
        assertEquals(reads, fake.reads.size)
    }

    /** See core's Mp4SubtitleExtractorTest for how the two files were made. */
    @Test
    fun textInsideAnMp4IsReadOnceWhereverItsIndexIs() {
        for (name in listOf("moov-at-end.mp4", "moov-at-front.mp4")) {
            fake.file = "/$name"
            fake.container = "mp4"
            fake.streams = listOf(Triple(1, "mov_text", "jpn"), Triple(2, "mov_text", "eng"))
            // a new part key, as for a file that changed on the server
            fake.partVersion = name
            val playback = app.serverPlayback(film)
            fake.requests.clear()
            val problems = mutableListOf<SubtitleProblem>()
            val tracks = app.loadSubtitles(film, playback) { problems += it }
            assertEquals(emptyList<SubtitleProblem>(), problems)
            assertEquals(listOf("今日は勉強", "Study today"), tracks.map { it.cues.first().text })
            assertEquals(listOf(6, 6), tracks.map { it.cues.size })
            val reads = fake.reads.size
            assertTrue("$name: $reads requests", reads in 2..14)
            assertTrue(app.openPictureTracks(film, tracks, playback).isEmpty())
            assertEquals(tracks, app.loadSubtitles(film, playback))
            assertEquals(reads, fake.reads.size)
        }
    }

    /** As the player has it: the stream proxied to mpv, and the lines inside the video in the panel. */
    @Test(timeout = 60_000)
    fun anMp4PlaysWithItsSubtitles() {
        fake.file = "/moov-at-end.mp4"
        fake.container = "mp4"
        fake.streams = listOf(Triple(1, "mov_text", "jpn"))
        assertSays("今日は勉強")
    }

    /** `vobsub-dvb.mkv` is core's `ffmpeg-vobsub-dvb.mkv` (see its DiscPicturesTest). */
    @Test(timeout = 60_000)
    fun vobSubAndDvbAreTimedThroughTheIndexAndFetchedALineAtATime() {
        testModels(app.dataDir, "eng")
        fake.file = "/vobsub-dvb.mkv"
        for ((stream, codec) in listOf(1 to "dvd_subtitle", 3 to "dvb_subtitle")) {
            fake.streams = listOf(Triple(stream, codec, "eng"))
            fake.partVersion = codec
            val playback = app.serverPlayback(film)
            fake.requests.clear()
            val problems = mutableListOf<SubtitleProblem>()
            val track = app.openPictureTracks(film, emptyList(), playback) { problems += it }.single()
            assertEquals(emptyList<SubtitleProblem>(), problems)
            assertEquals(null, app.pictureSubtitleNote(playback, emptyList()))
            assertEquals(listOf(0.0, 3.0), track.cues.map { it.start })
            val timing = fake.reads.size
            assertTrue("$codec: $timing requests", timing in 1..10)
            app.openPictureTracks(film, emptyList(), playback).single().pictures!!.close()
            assertEquals(timing, fake.reads.size)

            val lines = track.pictures!!
            if (runCatching { TesseractLib.INSTANCE }.isSuccess) {
                lines.start()
                lines.want(1, ahead = 0)
                val until = System.currentTimeMillis() + 20_000
                while (lines.readCount < 1 && System.currentTimeMillis() < until) Thread.sleep(20)
                assertEquals("Today we study outside", track.cues[1].text)
                assertEquals("a request a line", timing + 1, fake.reads.size)
            }
            lines.close()
        }
    }

    /** A server that gives the text of its tracks, as Jellyfin does, is only asked where the file won't do. */
    @Test
    fun textInsideAnMkvIsReadThroughTheIndexBeforeTheServerIsAsked() {
        val asked = mutableListOf<Int>()
        val server = object : MediaServer by FakeMediaServer(account) {
            override val givesEmbeddedText = true
            override fun subtitleText(playback: Playback, track: RemoteSubtitle): SubtitleText {
                asked += track.index
                return SubtitleText("Given.eng.srt", "1\n00:00:00,000 --> 00:00:01,000\nFrom the server\n")
            }
        }
        val subtitles = ServerSubtitles(EmbeddedSubtitleCache(File(dir, "tracks")), { listOf("en") }, { _, _ -> }) { _, _ ->
            error("no pictures here")
        }
        fun load(file: String, language: String, external: Boolean = false): List<String> {
            fake.file = file
            fake.requests.clear()
            asked.clear()
            val track = RemoteSubtitle(1, language, null, "subrip", external, picture = false, default = false)
            val playback = Playback(
                "7", "${fake.url}/library/parts/1/2/file.mkv", mapOf("X-Plex-Token" to TOKEN), "mkv", 30.0,
                listOf(track), "7", null, version = "$file $external",
            )
            val problems = mutableListOf<SubtitleProblem>()
            val tracks = subtitles.load(file, server, playback) { problems += it }
            assertEquals(emptyList<SubtitleProblem>(), problems)
            return tracks.map { it.cues.first().text }
        }

        assertEquals(listOf("Study today"), load("/pictures.mkv", "eng"))
        assertEquals(emptyList<Int>(), asked)
        // the index doesn't list the track
        assertEquals(listOf("From the server"), load("/uncued.mkv", "jpn"))
        assertEquals(listOf(1), asked)
        // the file answers with an error
        fake.ranges = "error"
        assertEquals(listOf("From the server"), load("/episode.mkv", "eng"))
        fake.ranges = "part"
        // a file beside the video isn't in it
        assertEquals(listOf("From the server"), load("/pictures.mkv", "eng", external = true))
        assertTrue(fake.reads.isEmpty())
    }

    private fun message(problem: SubtitleProblem) = problem.message("Living room")

    private fun problems(): List<SubtitleProblem> {
        val problems = mutableListOf<SubtitleProblem>()
        app.loadSubtitles(film, app.serverPlayback(film)) { problems += it }
        return problems
    }

    /** What the player says about [film]'s subtitles. */
    private fun assertSays(expected: String) {
        assumeTrue("no libmpv here", runCatching { MpvLib.INSTANCE }.isSuccess)
        val player = MpvPlayer()
        player.property("ao", "null")
        val session = app.session(player, film)
        try {
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, PlayerKeys(), {}, {}) } }
                waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty() }
            }
        } finally {
            session.close()
            player.destroy()
        }
    }

    @Test(timeout = 60_000)
    fun anIndexWithoutTheSubtitlesIsSaidSo() {
        fake.file = "/uncued.mkv"
        fake.streams = listOf(Triple(1, "srt", "jpn"))
        assertSays("Mizune can't read the subtitles inside this video, because the video file's index doesn't list them.")
    }

    @Test(timeout = 60_000)
    fun anotherContainerIsSaidSoWithoutReadingTheFile() {
        fake.container = "avi"
        fake.streams = listOf(Triple(1, "srt", "jpn"))
        assertSays("Mizune can only read subtitles inside a video on Living room when the video is an MKV or MP4 file.")
        assertTrue(fake.reads.none { it.range?.startsWith("bytes=0-16383") == true })
    }

    @Test(timeout = 60_000)
    fun aServerSendingTheWholeVideoIsSaidSo() {
        fake.ranges = "whole"
        assertSays("Living room sent the whole video when asked for part of it, so Mizune can't read the subtitles inside this video.")
    }

    @Test(timeout = 60_000)
    fun aFailedReadIsSaidSo() {
        fake.ranges = "error"
        assertSays("Mizune couldn't fetch this video's subtitles from Living room.")
    }

    @Test(timeout = 60_000)
    fun aVideoWithoutSubtitlesStillSaysThereAreNone() {
        fake.streams = emptyList()
        assertSays("No text subtitles found for this video.")
    }

    @Test
    fun theReasonsReachTheCaller() {
        fake.file = "/uncued.mkv"
        fake.streams = listOf(Triple(1, "srt", "jpn"))
        assertEquals(listOf(SubtitleProblem.Uncued), problems())
        // the track the server describes isn't there
        fake.streams = listOf(Triple(1, "ass", "jpn"))
        assertEquals(listOf(SubtitleProblem.Unreadable), problems())
        assertTrue(message(SubtitleProblem.Unreadable).endsWith("."))
    }

    @Test
    fun pictureSubtitlesInAnMp4AreSaidToNeedMkv() {
        fake.container = "mp4"
        fake.streams = listOf(Triple(1, "dvd_subtitle", "jpn"))
        val problems = mutableListOf<SubtitleProblem>()
        assertTrue(app.openPictureTracks(film, emptyList(), app.serverPlayback(film)) { problems += it }.isEmpty())
        assertEquals(
            listOf("Mizune can only read picture subtitles inside a video on Living room when the video is an MKV file."),
            problems.map(::message),
        )
        assertTrue(fake.reads.isEmpty())
    }

    @Test(timeout = 60_000)
    fun theKnownWordShareReadsNoPictures() = runDesktopComposeUiTest {
        app.serverLibrary.loadHome(account)
        app.servers.check()
        setContent { rememberComprehension(app, setOf("今日"), film) }
        waitUntil(timeoutMillis = 20_000) { fake.reads.isNotEmpty() }
        Thread.sleep(500)
        waitForIdle()
        // the English text track's few reads, and none for the PGS one
        assertTrue("${fake.reads.size}", fake.reads.size <= 12)
    }
}
