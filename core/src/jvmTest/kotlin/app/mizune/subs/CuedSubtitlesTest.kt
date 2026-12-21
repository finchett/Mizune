package app.mizune.subs

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

internal const val TOKEN = "made-up-token"

/** Serves one file with byte ranges, or ignores them if [whole]. */
internal class RangeServer(var file: ByteArray) : AutoCloseable {
    class Request(val from: Long, val to: Long, val url: String)

    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var whole = false
    /** Bytes of body got out before the reader hung up. */
    @Volatile var written = 0L
    @Volatile var done = false
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { exchange ->
            try {
                if (exchange.requestHeaders.getFirst("X-Token") != TOKEN) {
                    exchange.sendResponseHeaders(401, -1)
                } else {
                    val range = exchange.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-')
                    val from = range[0].toLong()
                    val to = minOf(range[1].toLong(), file.size - 1L)
                    requests += Request(from, to, exchange.requestURI.toString())
                    if (whole) {
                        exchange.sendResponseHeaders(200, file.size.toLong())
                        var at = 0
                        while (at < file.size) {
                            val n = minOf(65536, file.size - at)
                            exchange.responseBody.write(file, at, n)
                            at += n
                            written = at.toLong()
                        }
                    } else {
                        exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${file.size}")
                        exchange.sendResponseHeaders(206, to - from + 1)
                        exchange.responseBody.write(file, from.toInt(), (to - from + 1).toInt())
                    }
                }
            } catch (_: IOException) {
            } finally {
                runCatching { exchange.close() }
                done = true
            }
        }
        start()
    }

    fun source(budget: Long = 1L shl 24) =
        HttpRangeSource("http://127.0.0.1:${server.address.port}/video", mapOf("X-Token" to TOKEN), budget)

    val asked get() = requests.sumOf { it.to - it.from + 1 }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }
}

/** Writes just enough Matroska: a video track of filler and a text track, in the layouts wanted. */
private class Mkv(
    val relative: Boolean = true,
    val cueDuration: Boolean = true,
    val blockDuration: Boolean = true,
    val cueSubtitles: Boolean = true,
    val secondSeekHead: Boolean = false,
    val cuesFirst: Boolean = false,
    /** Bytes the cluster's size is written in; 0 for an unknown size. */
    val clusterSizeLength: Int = 4,
    val zlib: Boolean = false,
) {
    private fun element(id: Long, payload: ByteArray, sizeLength: Int = 8): ByteArray {
        val out = ByteArrayOutputStream()
        for (shift in 24 downTo 0 step 8) if (id shr shift != 0L) out.write((id shr shift).toInt())
        if (sizeLength == 0) {
            out.write(0xFF)
        } else {
            val size = payload.size.toLong() or (1L shl (7 * sizeLength))
            for (i in sizeLength - 1 downTo 0) out.write((size shr (8 * i)).toInt())
        }
        out.write(payload)
        return out.toByteArray()
    }

    private fun uint(id: Long, value: Long) = element(id, ByteArray(8) { (value shr (8 * (7 - it))).toByte() }, 1)
    private fun text(id: Long, value: String) = element(id, value.toByteArray(), 1)
    private fun join(vararg parts: ByteArray) = parts.fold(ByteArray(0)) { all, part -> all + part }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = java.util.zip.Deflater().apply { setInput(data); finish() }
        val out = ByteArray(data.size + 64)
        return out.copyOf(deflater.deflate(out))
    }

    fun build(lines: List<String>): ByteArray {
        val encoding = if (zlib) element(0x6D80, element(0x6240, element(0x5034, uint(0x4254, 0)))) else ByteArray(0)
        val tracks = element(
            0x1654AE6B,
            join(
                element(0xAE, join(uint(0xD7, 1), uint(0x83, 1), text(0x86, "V_TEST"))),
                element(0xAE, join(uint(0xD7, 2), uint(0x83, 17), text(0x86, "S_TEXT/UTF8"), text(0x22B59C, "jpn"), encoding)),
            ),
        )
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000))
        class Placed(val cluster: Int, val relative: Int, val time: Long)
        val clusters = ByteArrayOutputStream()
        val placed = lines.mapIndexed { i, line ->
            val at = clusters.size()
            val timestamp = uint(0xE7, i * 2000L)
            val video = element(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte()) + ByteArray(20_000), 3)
            val data = if (zlib) deflate(line.toByteArray()) else line.toByteArray()
            val block = element(0xA1, byteArrayOf(0x82.toByte(), 0, 100, 0) + data, 2)
            val group = element(0xA0, if (blockDuration) block + uint(0x9B, 1500) else block, 2)
            clusters.write(element(0x1F43B675, join(timestamp, video, group), clusterSizeLength))
            Placed(at, timestamp.size + video.size, i * 2000L + 100)
        }
        // the positions are all written eight bytes long, so their values don't change any lengths
        fun seek(id: Long, position: Long) =
            element(0x4DBB, join(element(0x53AB, ByteArray(4) { (id shr (8 * (3 - it))).toByte() }, 1), uint(0x53AC, position)))
        fun cues(clusterStart: Long) = element(
            0x1C53BB6B,
            join(
                *placed.map { p ->
                    val position = join(
                        uint(0xF7, if (cueSubtitles) 2 else 1),
                        uint(0xF1, clusterStart + p.cluster),
                        if (relative) uint(0xF0, p.relative.toLong()) else ByteArray(0),
                        if (cueDuration) uint(0xB2, 1500) else ByteArray(0),
                    )
                    element(0xBB, join(uint(0xB3, p.time), element(0xB7, position)))
                }.toTypedArray(),
            ),
        )
        fun head(clusterStart: Long, cuesAt: Long, secondAt: Long): ByteArray {
            val first = if (secondSeekHead) seek(0x114D9B74, secondAt) else seek(0x1C53BB6B, cuesAt)
            val seekHead = element(0x114D9B74, first)
            val front = if (cuesFirst) cues(clusterStart) else ByteArray(0)
            return join(seekHead, info, tracks, front)
        }
        val clusterStart = head(0, 0, 0).size.toLong()
        val tail = cues(clusterStart)
        val cuesAt = clusterStart + clusters.size()
        val secondAt = cuesAt + if (cuesFirst) 0 else tail.size
        val body = join(
            head(clusterStart, if (cuesFirst) clusterStart - tail.size else cuesAt, secondAt),
            clusters.toByteArray(),
            if (cuesFirst) ByteArray(0) else tail,
            if (secondSeekHead) element(0x114D9B74, seek(0x1C53BB6B, cuesAt)) else ByteArray(0),
        )
        return element(0x1A45DFA3, ByteArray(0)) + element(0x18538067, body)
    }
}

class CuedSubtitlesTest {
    private val server = RangeServer(ByteArray(0))

    @After
    fun tidy() {
        server.close()
        assertTrue(server.requests.none { TOKEN in it.url })
    }

    private fun resource(name: String) = javaClass.getResourceAsStream("/mkv/$name")!!.use { it.readBytes() }

    private fun local(bytes: ByteArray): Pair<List<SubtitleTrack>, List<ImageSubtitleTrack>> {
        val file = Files.createTempFile("mizune", ".mkv").toFile()
        try {
            file.writeBytes(bytes)
            return RandomAccessFile(file, "r").use { MatroskaSubtitleExtractor(it.channel).extractAll() }
        } finally {
            file.delete()
        }
    }

    private val japanese = WantedTrack(1, "subrip", "jpn")
    private val english = WantedTrack(2, "ass", "eng")
    private val pictures = WantedTrack(3, "PGSSUB", "jpn")

    private fun text(found: CuedTrack) = (found as CuedTrack.Text).track

    /**
     * `mkvmerge.mkv` (mkvmerge 99, which compresses the PGS track) holds a 30 s 160×90 `testsrc2`
     * video, Japanese SRT, English ASS and a Japanese PGS track of six made-up shapes written for
     * it. `ffmpeg.mkv` is `ffmpeg -i mkvmerge.mkv -map 0 -c copy` (ffmpeg 9), which doesn't.
     */
    @Test
    fun readsARealMuxersTextTracksInAFewSmallRequests() {
        for (name in listOf("mkvmerge.mkv", "ffmpeg.mkv")) {
            server.file = resource(name)
            server.requests.clear()
            val found = MatroskaSubtitleExtractor(server.source()).extractCued(listOf(japanese, english))
            val expected = local(server.file).first
            assertEquals(name, expected, found.map(::text))
            assertEquals(6, text(found[0]).cues.size)
            assertTrue("$name: ${server.requests.size} requests", server.requests.size <= 16)
            // the first window, and little more: the video is never read
            assertTrue("$name: ${server.asked} of ${server.file.size}", server.asked < 40_000)
        }
    }

    @Test
    fun timesPicturesFromTheirStartsAndFetchesOnlyThoseAskedFor() {
        for (name in listOf("mkvmerge.mkv", "ffmpeg.mkv")) {
            server.file = resource(name)
            server.requests.clear()
            val index = (MatroskaSubtitleExtractor(server.source()).extractCued(listOf(pictures)).single() as CuedTrack.Picture).index
            assertTrue("$name: ${server.asked} of ${server.file.size}", server.asked < 70_000)
            assertTrue(server.requests.all { it.to - it.from < HttpRangeSource.WINDOW })

            val fetched = CopyOnWriteArrayList<Long>()
            val track = index.open { at, length -> fetched += at; server.source().bytes(at, length) }
            val expected = local(server.file).second.single()
            assertEquals(name, expected.lines.map { listOf(it.start, it.end, it.epochStart, it.block) },
                track.lines.map { listOf(it.start, it.end, it.epochStart, it.block) })
            assertEquals(6, track.lineCount)
            assertTrue("nothing but timing yet", fetched.isEmpty())

            val image = track.image(1)!!
            assertArrayEquals(expected.image(1)!!.pixels, image.pixels)
            assertEquals("one line, one block", 1, fetched.size)
        }
    }

    @Test
    fun anOnDemandTrackReadsOnlyTheLinesAskedFor() {
        server.file = resource("ffmpeg.mkv")
        val index = (MatroskaSubtitleExtractor(server.source()).extractCued(listOf(pictures)).single() as CuedTrack.Picture).index
        val fetched = CopyOnWriteArrayList<Long>()
        val broken = java.util.concurrent.atomic.AtomicBoolean(true)
        val track = index.open { at, length ->
            fetched += at
            if (broken.get()) throw IOException("unreachable")
            server.source().bytes(at, length)
        }
        val saved = CopyOnWriteArrayList<List<String?>>()
        val store = object : LineStore {
            override fun load(): List<String?>? = null
            override fun save(texts: List<String?>) { saved += texts }
        }
        val recognizer = object : TextRecognizer {
            override fun read(image: SubtitleImage) = "read"
        }
        val lines = PictureLines(track, { recognizer }, store)
        fun waitFor(condition: () -> Boolean) {
            val until = System.currentTimeMillis() + 5_000
            while (!condition()) {
                if (System.currentTimeMillis() > until) fail("timed out")
                Thread.sleep(10)
            }
        }
        lines.start()
        lines.want(0, ahead = 1)
        waitFor { fetched.size == 2 }
        Thread.sleep(100)
        assertEquals("a failed fetch isn't a read line", 0, lines.readCount)

        broken.set(false)
        lines.want(1, ahead = 1)
        waitFor { lines.readCount == 2 }
        Thread.sleep(200)
        assertEquals("nothing is read in the background", 2, lines.readCount)
        lines.close()
        waitFor { saved.isNotEmpty() && saved.last().count { it != null } == 2 }
    }

    private val lines = listOf("一つ目", "二つ目", "three", "four")
    private val wanted = WantedTrack(1, "srt", "jpn")

    private fun read(mkv: Mkv): SubtitleTrack {
        server.file = mkv.build(lines)
        server.requests.clear()
        return text(MatroskaSubtitleExtractor(server.source()).extractCued(listOf(wanted)).single())
    }

    private val expected = lines.mapIndexed { i, line -> Cue(i * 2.0 + 0.1, i * 2.0 + 1.6, line) }

    private fun check(mkv: Mkv) {
        val cues = read(mkv).cues
        assertEquals(lines, cues.map { it.text })
        for ((a, b) in expected.zip(cues)) {
            assertEquals(a.start, b.start, 0.001)
            assertEquals(a.end, b.end, 0.001)
        }
    }

    @Test
    fun findsBlocksWhateverTheClustersSizeFieldIs() {
        for (length in listOf(0, 3, 4, 8)) check(Mkv(clusterSizeLength = length))
    }

    @Test
    fun followsASecondSeekHeadAndCuesAtTheFront() {
        check(Mkv(secondSeekHead = true))
        check(Mkv(cuesFirst = true))
    }

    @Test
    fun inflatesCompressedBlocks() = check(Mkv(zlib = true))

    @Test
    fun walksAClusterWhenItsBlockIsNotPlaced() {
        check(Mkv(relative = false))
        check(Mkv(relative = false, clusterSizeLength = 0))
        // only block headers: the video frames are skipped over
        assertTrue("${server.asked}", server.asked < server.file.size * 2)
    }

    @Test
    fun takesTheBlocksDurationOrFillsTheEndIn() {
        check(Mkv(cueDuration = false))
        check(Mkv(blockDuration = false))
        val cues = read(Mkv(cueDuration = false, blockDuration = false)).cues
        assertEquals(cues[1].start, cues[0].end, 0.001)
        assertEquals(cues[3].start + 5, cues[3].end, 0.001)
    }

    @Test
    fun saysWhenTheIndexLeavesATrackOut() {
        server.file = Mkv(cueSubtitles = false).build(lines)
        assertEquals(CuedTrack.Uncued, MatroskaSubtitleExtractor(server.source()).extractCued(listOf(wanted)).single())
        assertTrue("the file isn't walked", server.requests.size <= 2)
    }

    @Test
    fun matchesTheServersTrackByPlaceCodecAndLanguage() {
        server.file = resource("mkvmerge.mkv")
        val found = MatroskaSubtitleExtractor(server.source()).extractCued(
            listOf(
                english,
                WantedTrack(1, "ass", "jpn"), // another codec there
                WantedTrack(1, "srt", "eng"), // another language there
                WantedTrack(0, "srt", null), // the video
                WantedTrack(9, "srt", "jpn"),
                WantedTrack(1, "srt", null),
            ),
        )
        assertEquals("en", SubtitleFiles.codeForTag(text(found[0]).language))
        assertEquals(List(4) { CuedTrack.Unreadable }, found.subList(1, 5))
        assertEquals("今日は勉強", text(found[5]).cues.first().text)
    }

    @Test
    fun aFileThatIsNotMatroskaIsUnreadable() {
        server.file = ByteArray(100_000) { 7 }
        assertEquals(CuedTrack.Unreadable, MatroskaSubtitleExtractor(server.source()).extractCued(listOf(wanted)).single())
        assertEquals(1, server.requests.size)
    }

    @Test
    fun joinsNearbyRangesAndSplitsLongOnes() {
        server.file = ByteArray(3 shl 20) { it.toByte() }
        val source = server.source()
        source.size
        server.requests.clear()
        source.prefetch(listOf(100_000L until 100_050, 101_000L until 101_050, 103_000L until 103_100, 500_000L until 500_010))
        assertEquals(listOf(100_000L to 103_099L, 500_000L to 500_009L), server.requests.map { it.from to it.to }.sortedBy { it.first })
        server.requests.clear()
        // what's already here isn't asked for again
        source.prefetch(listOf(100_000L until 103_100, 1_000_000L until 3_100_000))
        assertEquals(3, server.requests.size)
        assertTrue(server.requests.all { it.to - it.from < 1 shl 20 })
        val out = java.nio.ByteBuffer.allocate(4)
        source.read(2_048_574, out)
        assertArrayEquals(server.file.copyOfRange(2_048_574, 2_048_574 + out.position()), out.array().copyOf(out.position()))
        assertEquals(3, server.requests.size)
    }

    @Test(timeout = 30_000)
    fun hangsUpOnAServerThatSendsTheWholeVideo() {
        server.file = ByteArray(64 shl 20)
        server.whole = true
        try {
            MatroskaSubtitleExtractor(server.source()).extractCued(listOf(wanted))
            fail("read it anyway")
        } catch (e: RangeNotHonoured) {
            assertEquals(200, e.status)
        }
        while (!server.done) Thread.sleep(10)
        // what the sockets' buffers took before the hang-up, not the video
        assertTrue("${server.written}", server.written < 16 shl 20)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun stopsAtItsBudget() {
        server.file = Mkv().build(lines)
        try {
            MatroskaSubtitleExtractor(server.source(budget = 100)).extractCued(listOf(wanted))
            fail("went past it")
        } catch (e: RangeBudgetExceeded) {
            assertNull(e.cause)
        }
        assertTrue(server.requests.isEmpty())
    }
}
