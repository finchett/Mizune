package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A BIF of [pictures], one for every [unit] milliseconds, laid out as Plex writes them. */
internal fun bif(pictures: List<ByteArray>, unit: Int = 2000, end: Int = -1): ByteArray {
    val table = 64 + 8 * (pictures.size + 1)
    val file = ByteBuffer.allocate(table + pictures.sumOf { it.size }).order(ByteOrder.LITTLE_ENDIAN)
    file.put(byteArrayOf(0x89.toByte(), 'B'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 13, 10, 26, 10))
    file.putInt(0).putInt(pictures.size).putInt(unit)
    file.position(64)
    var offset = table
    pictures.forEachIndexed { i, picture ->
        file.putInt(i).putInt(offset)
        offset += picture.size
    }
    file.putInt(end).putInt(offset)
    pictures.forEach { file.put(it) }
    return file.array()
}

class ServerPreviewsTest {
    private val client = ClientInfo("1.2", "Test laptop", "device-1")
    private val pictures = listOf("first", "second picture", "third").map { it.toByteArray() }

    // --- the BIF file ---------------------------------------------------------------------------

    @Test
    fun readsABif() {
        val index = BifPreviews.parse(bif(pictures))!!
        pictures.forEachIndexed { i, picture -> assertArrayEquals(picture, index.image(i)) }
        assertNull(index.image(3))
        assertNull(index.image(-1))
        assertEquals(
            listOf(0, 0, 1, 1, 2, 2),
            listOf(0.0, 1.999, 2.0, 3.9, 4.0, 90.0).map { index.at(it).image },
        )
        assertNull(index.at(2.0).crop)
    }

    @Test
    fun aTimestampUnitOfNoneIsASecond() {
        assertEquals(1, BifPreviews.parse(bif(pictures, unit = 0))!!.at(1.5).image)
    }

    @Test
    fun aBifThatIsNotWholeIsRefused() {
        val whole = bif(pictures)
        assertNull(BifPreviews.parse(ByteArray(0)))
        assertNull(BifPreviews.parse("<html>not found</html>".toByteArray() + ByteArray(100)))
        assertNull("the end marker is missing", BifPreviews.parse(bif(pictures, end = 3)))
        assertNull("cut short", BifPreviews.parse(whole.copyOf(whole.size - 1)))
        assertNull("no pictures", BifPreviews.parse(bif(emptyList())))
        val counted = whole.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(12, Int.MAX_VALUE) }
        assertNull(BifPreviews.parse(counted))
        val early = whole.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(64 + 8 + 4, 3) }
        assertNull("an offset goes backwards", BifPreviews.parse(early))
    }

    @Test
    fun readingStopsPastTheLimit() {
        assertArrayEquals(ByteArray(10), ByteArrayInputStream(ByteArray(10)).readUpTo(10))
        val long = ByteArrayInputStream(ByteArray(1_000_000))
        assertNull(long.readUpTo(10))
        assertTrue(long.available() > 800_000)
    }

    // --- Jellyfin -------------------------------------------------------------------------------

    private fun sheets(width: Int, interval: Int = 10_000) =
        """"$width":{"Width":$width,"Height":${width * 9 / 16},"TileWidth":3,"TileHeight":2,"ThumbnailCount":14,"Interval":$interval,"Bandwidth":1}"""

    private fun jellyfin(trickplay: String?, test: (JellyfinServer, Playback, FakeHttp) -> Unit) {
        FakeHttp { request ->
            when {
                request.path == "/System/Info/Public" -> Reply("""{"Id":"server-1"}""")
                request.path == "/Items/a1" -> Reply("""{"Id":"a1","Type":"Episode"${trickplay?.let { ""","Trickplay":$it""" }.orEmpty()}}""")
                request.path == "/Videos/a1/Trickplay/320/0.jpg" -> Reply(200, "sheet".toByteArray())
                request.path == "/Videos/a1/Trickplay/320/1.jpg" -> Reply(200, ByteArray(MAX_PREVIEW_IMAGE + 1))
                else -> Reply(404)
            }
        }.use { fake ->
            val account = ServerAccount("local-1", ServerKind.Jellyfin, "Home server", "server-1", listOf(fake.address), "user-1", "aki")
            val playback = Playback("a1", "", emptyMap(), "mkv", 140.0, emptyList(), "source1", null)
            test(JellyfinServer(account, "secret-token", client), playback, fake)
            assertTrue(fake.requests.none { "secret-token" in it.path || "secret-token" in it.query })
        }
    }

    @Test
    fun jellyfinsSheetsAreTheNearestWidthAndTiled() =
        jellyfin("""{"other":{${sheets(640)}},"source1":{${sheets(160)},${sheets(320)},${sheets(1280)}}}""") { server, playback, fake ->
            val previews = server.previews(playback, 384)!!
            assertEquals(PreviewSpot(0, PreviewCrop(0, 0, 320, 180)), previews.at(0.0))
            assertEquals(PreviewSpot(0, PreviewCrop(640, 0, 320, 180)), previews.at(29.9))
            assertEquals(PreviewSpot(0, PreviewCrop(640, 180, 320, 180)), previews.at(55.0))
            assertEquals(PreviewSpot(1, PreviewCrop(0, 0, 320, 180)), previews.at(60.0))
            // the last sheet holds two of its six, and a time past the end keeps to the last of them
            assertEquals(PreviewSpot(2, PreviewCrop(320, 0, 320, 180)), previews.at(130.0))
            assertEquals(previews.at(130.0), previews.at(500.0))
            assertArrayEquals("sheet".toByteArray(), previews.image(0))
            assertNull("too large", previews.image(1))
            assertNull("not there", previews.image(2))
            assertTrue("fields=Trickplay" in fake.requests.single { it.path == "/Items/a1" }.query)
            val sheet = fake.requests.first { it.path.endsWith("/0.jpg") }
            assertEquals("mediaSourceId=source1", sheet.query)
            assertTrue("secret-token" in sheet.headers.getValue("authorization"))
        }

    @Test
    fun jellyfinWithoutSheetsForTheSourceHasNoPreviews() {
        for (trickplay in listOf(null, "{}", """{"other":{${sheets(320)}}}""", """{"source1":{${sheets(320, interval = 0)}}}""")) {
            jellyfin(trickplay) { server, playback, _ -> assertNull(server.previews(playback, 384)) }
        }
    }

    // --- Plex -----------------------------------------------------------------------------------

    private fun plex(indexes: String?, index: Reply, test: (ServerPreviews?, FakeHttp) -> Unit) {
        val part = """"id":6,"key":"/library/parts/6/1/file.mkv"${indexes?.let { ""","indexes":"$it"""" }.orEmpty()}"""
        FakeHttp { request ->
            when (request.path) {
                "/identity" -> Reply("""{"MediaContainer":{"machineIdentifier":"machine-1"}}""")
                "/library/metadata/30" -> Reply("""{"MediaContainer":{"Metadata":[{"Media":[{"Part":[{$part}]}]}]}}""")
                "/library/parts/6/indexes/sd" -> index
                "/library/parts/6/indexes/sd/4000" -> Reply(200, "single".toByteArray())
                else -> Reply(404)
            }
        }.use { fake ->
            val account = ServerAccount("local-1", ServerKind.Plex, "Home server", "machine-1", listOf(fake.address), "7", "Sample")
            val server = PlexServer(account, "secret-token", client)
            test(server.previews(server.playback("30"), 384), fake)
            assertTrue(fake.requests.none { "secret-token" in it.path || "secret-token" in it.query })
        }
    }

    @Test
    fun plexsIndexIsFetchedOnce() = plex("sd", Reply(200, bif(pictures))) { previews, fake ->
        assertArrayEquals(pictures[1], previews!!.image(previews.at(2.5).image))
        assertArrayEquals(pictures[2], previews.image(previews.at(5.0).image))
        val request = fake.requests.single { "/indexes/" in it.path }
        assertEquals("secret-token", request.headers["x-plex-token"])
    }

    @Test
    fun aLargeOrUnreadableIndexIsReadAPictureAtATime() {
        for (index in listOf(ByteArray(MAX_PREVIEW_INDEX + 1), "not a BIF".toByteArray())) {
            plex("sd", Reply(200, index)) { previews, fake ->
                assertNotNull(previews)
                val spot = previews!!.at(5.5)
                assertArrayEquals("single".toByteArray(), previews.image(spot.image))
                assertNull(previews.image(previews.at(9.0).image))
                assertTrue(fake.requests.any { it.path == "/library/parts/6/indexes/sd/4000" })
            }
        }
    }

    @Test
    fun plexWithoutAnIndexHasNoPreviews() {
        plex(null, Reply(200, bif(pictures))) { previews, fake ->
            assertNull(previews)
            assertTrue(fake.requests.none { "/indexes/" in it.path })
        }
        plex("sd", Reply(404)) { previews, _ -> assertNull(previews) }
    }
}
