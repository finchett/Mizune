package app.mizune.subs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * VobSub and DVB picture subtitles.
 *
 * `ffmpeg-vobsub-dvb.mkv` (ffmpeg 9) has a tiny `testsrc2` video and five picture tracks, made from
 * PGS streams that a throwaway program wrote: a picture of known shapes from 0 to 1 s, then the
 * words "Today we study outside", white with a black outline, from 3 to 5 s. The shapes are a black
 * box with a white box in it, crossed by a band: of one grey (luma 126), or in the "shaded" tracks
 * running through 197 greys.
 * In order: VobSub (`ffmpeg -fix_sub_duration -i plain.sup -c:s dvdsub`), DVB made from that
 * VobSub track (`-c:s dvbsub`, which ffmpeg writes with 4 bits a pixel), DVB from the PGS (8 bits
 * a pixel), shaded VobSub and shaded DVB. The five were muxed with `-map 0 ... -c copy`.
 * `mkvmerge-vobsub.mkv` (mkvmerge 99, which zlib-compresses VobSub) has the two VobSub tracks.
 */
class DiscPicturesTest {
    private fun resource(name: String) = javaClass.getResourceAsStream("/mkv/$name")!!.use { it.readBytes() }

    private fun local(name: String): List<ImageSubtitleTrack> {
        val file = Files.createTempFile("mizune", ".mkv").toFile()
        try {
            file.writeBytes(resource(name))
            return RandomAccessFile(file, "r").use { MatroskaSubtitleExtractor(it.channel).extractAll().second }
        } finally {
            file.delete()
        }
    }

    private fun SubtitleImage.at(x: Int, y: Int) = pixels[y * width + x].toInt() and 0xFF

    /**
     * The shapes as they are drawn, with the margin round them. VobSub keeps the picture's whole
     * area, which has a clear [border] of 4 pixels; DVB is cropped to the black box.
     */
    private fun shapes(x: Int, y: Int, border: Int, band: (Int) -> Int): Int {
        val sx = x - PICTURE_MARGIN + 4 - border
        val sy = y - PICTURE_MARGIN + 4 - border
        // only the white box is drawn dark: black on black is as white as the page
        if (sx !in 8 until 40 || sy !in 8 until 24) return 255
        return if (sy in 14 until 18) band(sx) else 0
    }

    private fun assertShapes(image: SubtitleImage, border: Int, tolerance: Int, band: (Int) -> Int) {
        assertEquals(40 + 2 * (border + PICTURE_MARGIN), image.width)
        assertEquals(24 + 2 * (border + PICTURE_MARGIN), image.height)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val expected = shapes(x, y, border, band)
                assertTrue("($x, $y) is ${image.at(x, y)}, not $expected", abs(image.at(x, y) - expected) <= tolerance)
            }
        }
    }

    @Test
    fun drawsEachTracksPicturesAndTimesThem() {
        val tracks = local("ffmpeg-vobsub-dvb.mkv")
        assertEquals(5, tracks.size)
        for (track in tracks) {
            assertEquals(2, track.lineCount)
            assertEquals(listOf(0.0, 3.0), track.lines.map { it.start })
            // the VobSub track that DVB was made from ends a little early
            for ((end, line) in listOf(1.0, 5.0).zip(track.lines)) assertEquals(end, line.end, 0.02)
            assertTrue(track.image(1)!!.pixels.count { it.toInt() == 0 } > 500)
        }
        fun ink(luma: Int) = 255 - (luma - 16) * 255 / 219
        // VobSub's four colours make the grey the nearest of the palette's, aaaaaa
        assertShapes(tracks[0].image(0)!!, border = 4, tolerance = 0) { 255 - 0xAA }
        assertShapes(tracks[1].image(0)!!, border = 0, tolerance = 2) { 255 - 0xAA }
        assertShapes(tracks[2].image(0)!!, border = 0, tolerance = 2) { ink(126) }
        // DVB from the PGS keeps every grey of the shaded band
        assertShapes(tracks[4].image(0)!!, border = 0, tolerance = 4) { ink(30 + (it - 8) * 197 / 32 * 190 / 197) }
        assertEquals(0, tracks[3].image(0)!!.at(PICTURE_MARGIN + 13, PICTURE_MARGIN + 13))
    }

    @Test
    fun readsVobSubThatIsCompressed() {
        val compressed = local("mkvmerge-vobsub.mkv")
        val plain = local("ffmpeg-vobsub-dvb.mkv")
        for ((a, b) in compressed.zip(listOf(plain[0], plain[3]))) {
            assertEquals(2, a.lineCount)
            for (line in 0..1) assertArrayEquals(b.image(line)!!.pixels, a.image(line)!!.pixels)
        }
    }

    @Test
    fun readsThemOverRangesThroughTheIndex() {
        RangeServer(ByteArray(0)).use { server ->
            // the tracks' places in the file, after the video
            val wanted = mapOf(
                "ffmpeg-vobsub-dvb.mkv" to listOf("dvd_subtitle", "DVBSUB", "dvb_subtitle", "vobsub", "dvb"),
                "mkvmerge-vobsub.mkv" to listOf("dvdsub", "vobsub"),
            )
            for ((name, codecs) in wanted) {
                server.file = resource(name)
                server.requests.clear()
                val found = MatroskaSubtitleExtractor(server.source())
                    .extractCued(codecs.mapIndexed { i, codec -> WantedTrack(i + 1, codec, "eng") })
                val indexes = found.map { (it as CuedTrack.Picture).index }
                val expected = local(name)
                val fetched = CopyOnWriteArrayList<Long>()
                for ((i, index) in indexes.withIndex()) {
                    val track = PictureIndex.fromJson(index.toJson()).open { at, length ->
                        fetched += at
                        server.source().bytes(at, length)
                    }
                    assertEquals(expected[i].lines.map { listOf(it.start, it.end, it.epochStart, it.block) },
                        track.lines.map { listOf(it.start, it.end, it.epochStart, it.block) })
                    val before = fetched.size
                    assertArrayEquals(expected[i].image(1)!!.pixels, track.image(1)!!.pixels)
                    assertEquals("one line, one block", before + 1, fetched.size)
                }
                assertTrue(server.requests.all { TOKEN !in it.url })
            }
        }
    }

    @Test
    fun aVobSubTracksTimingNeedsNoneOfItsPictures() {
        // blocks whose data can't be had still have their times
        val blocks = listOf(
            PictureBlock(1.0, 3.0) { error("not read") },
            PictureBlock(5.0, Double.NaN) { error("not read") },
            PictureBlock(8.0, Double.NaN) { error("not read") },
        )
        assertEquals(listOf(1.0 to 3.0, 5.0 to 8.0, 8.0 to 13.0), VobSubDecoder(null).lines(blocks).map { it.start to it.end })
    }

    // --- VobSub built by hand ---

    private fun nibbles(values: String): ByteArray {
        val digits = values.filter { it != ' ' }.let { if (it.length % 2 == 0) it else it + "0" }
        return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    /** A unit showing [width] × 2 pixels at (100, 200) with [even] and [odd] as its two lines' codes. */
    private fun unit(width: Int, even: ByteArray, odd: ByteArray): ByteArray {
        val control = 4 + even.size + odd.size
        fun word(value: Int) = bytes(value shr 8, value and 0xFF)
        val right = 100 + width - 1
        val area = bytes(0x06, 0x40 or (right shr 8), right and 0xFF, 0x0C, 0x80, 0xC9)
        // the first sequence starts faint, as a fade does, and has a colour change to be skipped
        val first = bytes(0x01, 0x03, 0x32, 0x10, 0x04, 0x11, 0x10, 0x07, 0x00, 0x06, 0xFF, 0xFF, 0xFF, 0xFF, 0x05) + area +
            bytes(0x06) + word(4) + word(4 + even.size) + bytes(0xFF)
        val second = control + 4 + first.size
        val commands = word(0) + word(second) + first + word(100) + word(second) + bytes(0x04, 0xFF, 0xF0, 0x02, 0xFF)
        return word(control + commands.size) + word(control) + even + odd + commands
    }

    @Test
    fun decodesEveryLengthOfRunWithThePaletteFromTheTrack() {
        // entries 0 to 3 are black, white, red and mid-grey; the rest black
        val setup = ("size: 720x576\npalette: 000000, ffffff, ff0000, 808080" + ", 000000".repeat(12) + "\n").toByteArray()
        // pixel values 0..3 are palette entries 0..3, value 0 transparent
        // even line: 1 of value 1, 4 of value 2, 16 of value 3, 64 of value 1, 0 of value 0 (to the end)
        val even = nibbles("5 12 043 0101 0000")
        // odd line: 63 of value 1, then 200 of value 2, past the end, which stops at it
        val odd = nibbles("0fd 0322")
        val image = VobSubDecoder(setup).decode(unit(100, even, odd))!!
        assertEquals(100 + 2 * PICTURE_MARGIN, image.width)
        assertEquals(2 + 2 * PICTURE_MARGIN, image.height)
        fun row(y: Int) = IntArray(100) { image.at(PICTURE_MARGIN + it, PICTURE_MARGIN + y) }
        val red = 255 - 76
        val grey = 255 - 128
        assertArrayEquals(IntArray(100) { if (it == 0) 0 else if (it < 5) red else if (it < 21) grey else if (it < 85) 0 else 255 }, row(0))
        assertArrayEquals(IntArray(100) { if (it < 63) 0 else red }, row(1))
        assertEquals(255, image.at(0, 0))

        // without a palette the pattern colour is the text
        val bare = VobSubDecoder(null).decode(unit(100, even, odd))!!
        assertEquals(0, bare.at(PICTURE_MARGIN, PICTURE_MARGIN))
        assertEquals(255, bare.at(PICTURE_MARGIN + 1, PICTURE_MARGIN))
    }

    @Test
    fun aVobSubUnitCutShortDrawsNothing() {
        val whole = unit(8, nibbles("21"), nibbles("21"))
        for (length in listOf(0, 3, 6, whole.size - 4)) assertNull(VobSubDecoder(null).decode(whole.copyOf(length)))
    }

    // --- DVB built by hand ---

    private fun segment(type: Int, data: ByteArray) =
        bytes(0x0F, type, 0, 1, data.size shr 8, data.size and 0xFF) + data

    private fun page(state: Int, vararg regions: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(bytes(30, state shl 2))
        for (id in regions) out.write(bytes(id, 0, 0, 10, 0, 20 + id * 8))
        return segment(0x10, out.toByteArray())
    }

    /** A region [width] × [height] of [depth] (1, 2 or 3 for 2, 4 or 8 bits) holding object [objectId], if any. */
    private fun region(width: Int, height: Int, depth: Int, objectId: Int?, id: Int = 0, fill: Boolean = true) = segment(
        0x11,
        bytes(id, if (fill) 0x08 else 0, width shr 8, width and 0xFF, height shr 8, height and 0xFF, depth shl 2, 0, 0, 0) +
            if (objectId == null) bytes() else bytes(0, objectId, 0, 0, 0, 0),
    )

    /** Full-range CLUT entries of [flag]'s table: entry to a luma, fully opaque. */
    private fun clut(flag: Int, vararg entries: Pair<Int, Int>) = segment(
        0x12,
        entries.fold(bytes(0, 0)) { all, (entry, luma) -> all + bytes(entry, flag or 1, luma, 128, 128, 0) },
    )

    private fun objectData(top: ByteArray, bottom: ByteArray = bytes(), id: Int = 7, keepOne: Boolean = false) = segment(
        0x13,
        bytes(0, id, if (keepOne) 2 else 0, top.size shr 8, top.size and 0xFF, bottom.size shr 8, bottom.size and 0xFF) + top + bottom,
    )

    /** Bits written as a string, padded to a byte. */
    private fun bits(vararg parts: String): ByteArray {
        val all = parts.joinToString("").filter { it != ' ' }.let { it.padEnd((it.length + 7) / 8 * 8, '0') }
        return ByteArray(all.length / 8) { all.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
    }

    private fun draw(vararg segments: ByteArray): SubtitleImage {
        val data = segments.fold(bytes()) { all, s -> all + s }
        val track = ImageSubtitleTrack("t", "eng", listOf(PictureBlock(1.0, 2.0, data)), DvbDecoder, onDemand = false, timing = null)
        assertEquals(1, track.lineCount)
        return track.image(0)!!
    }

    /** The pseudo-colours drawn on line [y], told apart by the greys in [greys]. */
    private fun SubtitleImage.codes(y: Int, greys: Map<Int, Int>) =
        (PICTURE_MARGIN until width - PICTURE_MARGIN).map { x -> greys.getValue(at(x, PICTURE_MARGIN + y)) }

    private fun runs(vararg runs: Pair<Int, Int>) = runs.flatMap { (length, code) -> List(length) { code } }

    /** The greys that lumas 71, 126, 180 and 235 come out as. */
    private val lumas = intArrayOf(71, 126, 180, 235)
    private val greys = mapOf(255 - 64 to 0, 255 - 128 to 1, 255 - 190 to 2, 0 to 3)
    private fun fourColours(flag: Int) = clut(flag, *IntArray(4) { it }.map { it to lumas[it] }.toTypedArray())

    @Test
    fun decodesTwoBitPixels() {
        val line = bits(
            "00010000", // data type: a 2-bit string
            "01", // one pixel of 1
            "00 1 010 10", // 5 of 2
            "00 0 1", // one of 0
            "00 0 0 01", // two of 0
            "00 0 0 10 0001 11", // 13 of 3
            "00 0 0 11 00000010 01", // 31 of 1
            "00 0 0 00", // the end
        )
        val image = draw(page(2, 0), region(53, 2, 1, 7), fourColours(0x80), objectData(line + bytes(0xF0)))
        val expected = runs(1 to 1, 5 to 2, 3 to 0, 13 to 3, 31 to 1)
        assertEquals(expected, image.codes(0, greys))
        // with no bottom field the top one is used again
        assertEquals(expected, image.codes(1, greys))
    }

    @Test
    fun decodesFourBitPixelsAndBothFields() {
        val colours = clut(0x40, 0 to 71, 1 to 126, 2 to 180, 15 to 235)
        val greys = mapOf(255 - 64 to 0, 255 - 128 to 1, 255 - 190 to 2, 0 to 15)
        val top = bits(
            "00010001",
            "0001", // one of 1
            "0000 0 001", // 3 of 0
            "0000 1 0 01 0010", // 5 of 2
            "0000 1 1 00", // one of 0
            "0000 1 1 01", // two of 0
            "0000 1 1 10 0001 1111", // 10 of 15
            "0000 1 1 11 00000010 0001", // 27 of 1
            "0000 0 000", // the end
        )
        val bottom = bits("00010001", "0000 1 1 11 00011000 0010", "0000 0 000") // 49 of 2
        val image = draw(page(2, 0), region(49, 2, 2, 7), colours, objectData(top + bytes(0xF0), bottom + bytes(0xF0)))
        assertEquals(runs(1 to 1, 3 to 0, 5 to 2, 3 to 0, 10 to 15, 27 to 1), image.codes(0, greys))
        assertEquals(runs(49 to 2), image.codes(1, greys))
    }

    @Test
    fun decodesEightBitPixels() {
        val colours = clut(0x20, 0 to 71, 1 to 126, 200 to 180, 255 to 235)
        val greys = mapOf(255 - 64 to 0, 255 - 128 to 1, 255 - 190 to 200, 0 to 255)
        val line = bytes(0x12, 0x01, 0xC8, 0x00, 0x03, 0x00, 0x85, 0xFF, 0x00, 0x00, 0xF0)
        val image = draw(page(2, 0), region(10, 2, 3, 7), colours, objectData(line))
        assertEquals(runs(1 to 1, 1 to 200, 3 to 0, 5 to 255), image.codes(0, greys))
    }

    @Test
    fun mapsShallowPixelsIntoDeeperRegions() {
        // 2-bit codes 0..3 in a 4-bit region are entries 0, 7, 8 and 15 until a map table says otherwise
        val colours = clut(0x40, 0 to 71, 7 to 126, 8 to 180, 15 to 235)
        val twoBit = bits("00010000", "01 10 11", "00 0 0 00")
        val mapped = bytes(0x20, 0xF8, 0x70) + twoBit + bytes(0xF0)
        val image = draw(page(2, 0), region(3, 4, 2, 7), colours, objectData(twoBit + bytes(0xF0) + mapped, twoBit + bytes(0xF0)))
        val greys = mapOf(255 - 64 to 0, 255 - 128 to 7, 255 - 190 to 8, 0 to 15, 255 to -1)
        assertEquals(listOf(7, 8, 15), image.codes(0, greys))
        assertEquals(listOf(8, 7, 0), image.codes(2, greys))
    }

    @Test
    fun usesTheDefaultColoursAndLeavesTheNonModifyingOne() {
        // no CLUT definition: entry 1 is white, 2 black and 3 grey
        val line = bits("00010000", "01 10 11", "00 0 0 00") + bytes(0xF0)
        val image = draw(page(2, 0), region(3, 2, 1, 7), objectData(line))
        assertEquals(listOf(0, 255, 255 - 128), (0..2).map { image.at(PICTURE_MARGIN + it, PICTURE_MARGIN) })

        // white behind, from an object drawn first; the second leaves it where it has colour 1
        val behind = bits("00010000", "01 01 01", "00 0 0 00") + bytes(0xF0)
        val over = draw(
            page(2, 0),
            segment(0x11, bytes(0, 0x08, 0, 3, 0, 2, 4, 0, 0, 0, 0, 6, 0, 0, 0, 0, 0, 7, 0, 0, 0, 0)),
            objectData(behind, id = 6),
            objectData(line, keepOne = true),
        )
        assertEquals(listOf(0, 255, 255 - 128), (0..2).map { over.at(PICTURE_MARGIN + it, PICTURE_MARGIN) })
    }

    @Test
    fun readsReducedRangeColoursAndWhereRegionsAre() {
        // Y in six bits, T in two: entry 1 is luma 232, entry 2 the same at half transparency
        val colours = segment(0x12, bytes(0, 0, 1, 0x80, 0xEA, 0x20, 2, 0x80, 0xEA, 0x22))
        val one = bits("00010000", "01", "00 0 0 00") + bytes(0xF0)
        val two = bits("00010000", "10", "00 0 0 00") + bytes(0xF0)
        val image = draw(
            page(2, 0, 1),
            region(1, 2, 1, 7, id = 0),
            region(1, 2, 1, 8, id = 1),
            colours,
            objectData(one, id = 7),
            objectData(two, id = 8),
        )
        // the second region is eight lines below the first
        assertEquals(10 + 2 * PICTURE_MARGIN, image.height)
        assertEquals(255 - 251, image.at(PICTURE_MARGIN, PICTURE_MARGIN))
        assertEquals(255 - 251 * 127 / 255, image.at(PICTURE_MARGIN, PICTURE_MARGIN + 8))
        assertEquals(255, image.at(PICTURE_MARGIN, PICTURE_MARGIN + 4))
    }

    @Test
    fun aRepeatedPageIsOneLineAndAnUpdateBuildsOnItsEpoch() {
        val line = bits("00010000", "01", "00 0 0 00") + bytes(0xF0)
        val other = bits("00010000", "10", "00 0 0 00") + bytes(0xF0)
        fun show(at: Double, state: Int, vararg segments: ByteArray) =
            PictureBlock(at, Double.NaN, segments.fold(page(state, 0)) { all, s -> all + s })
        val blocks = listOf(
            show(1.0, 2, region(1, 2, 1, 7), objectData(line)),
            show(2.0, 1, region(1, 2, 1, 7), objectData(line)), // sent again for late viewers
            show(3.0, 0, objectData(other)), // only the object changes
            PictureBlock(4.0, Double.NaN, page(0)),
        )
        val track = ImageSubtitleTrack("t", "eng", blocks, DvbDecoder, onDemand = false, timing = null)
        assertEquals(listOf(1.0 to 3.0, 3.0 to 4.0), track.lines.map { it.start to it.end })
        assertEquals(1, track.lines[1].epochStart)
        assertEquals(0, track.image(0)!!.at(PICTURE_MARGIN, PICTURE_MARGIN))
        // the update is drawn into the region from the page before it, in black, which is white here
        assertEquals(255, track.image(1)!!.at(PICTURE_MARGIN, PICTURE_MARGIN))
    }

    @Test
    fun damagedSegmentsDontThrow() {
        val whole = page(2, 0) + region(8, 2, 1, 7) + objectData(bits("00010000", "01", "00 0 0 00") + bytes(0xF0))
        for (length in 0..whole.size) {
            val track = ImageSubtitleTrack("t", "eng", listOf(PictureBlock(1.0, 2.0, whole.copyOf(length))), DvbDecoder, false, null)
            for (i in 0 until track.lineCount) track.image(i)
        }
    }
}
