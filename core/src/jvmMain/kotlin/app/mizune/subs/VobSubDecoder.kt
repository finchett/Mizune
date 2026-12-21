package app.mizune.subs

/**
 * DVD subtitles (VobSub). A block is one sub-picture unit: its size, where its control sequences
 * start, the run-length-encoded picture with two bits a pixel and its lines interlaced, then the
 * commands that say where it goes and which four colours it uses. [setup] is the track's
 * CodecPrivate, the text of an .idx file's header, which has the 16 colours to pick those from.
 */
internal class VobSubDecoder(setup: ByteArray?) : PictureDecoder {
    /** The luma of each of the palette's colours, or null if the track gives no palette. */
    private val palette: IntArray? = setup?.let(::parsePalette)

    // each block is a whole picture with its own time, so none has to be read for this
    override fun lines(blocks: List<PictureBlock>): List<LineSpan> =
        blocks.indices.map { LineSpan(blocks[it].start, shownUntil(blocks, it), it, it) }.filter { it.end > it.start }

    override fun render(blocks: List<PictureBlock>, line: LineSpan): SubtitleImage? = decode(blocks[line.block].data)

    /** What a unit's control sequences say about its picture. */
    private class Control {
        /** Palette entries and opacity (0–15) of pixel values 0 to 3. */
        val colours = IntArray(4) { it }
        var opacity: IntArray? = null
        var area: IntArray? = null // left, right, top, bottom
        var fields: IntArray? = null // where the even lines and the odd lines start
    }

    fun decode(data: ByteArray): SubtitleImage? {
        val control = readControl(data) ?: return null
        val (left, right, top, bottom) = control.area ?: return null
        val fields = control.fields ?: return null
        val opacity = control.opacity ?: return null
        val width = right - left + 1
        val height = bottom - top + 1
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) return null
        val greys = ByteArray(4) { value ->
            val entry = control.colours[value]
            // without a palette, the pattern colour is taken for the text and the rest for its outline
            val luma = palette?.get(entry) ?: if (value == 1) 255 else 0
            ink(luma, opacity[value] * 17)
        }
        val out = ByteArray((width + PICTURE_MARGIN * 2) * (height + PICTURE_MARGIN * 2)) { 0xFF.toByte() }
        val stride = width + PICTURE_MARGIN * 2
        for (field in 0..1) {
            val runs = Nibbles(data, fields[field])
            for (y in field until height step 2) {
                var x = 0
                val row = (y + PICTURE_MARGIN) * stride + PICTURE_MARGIN
                while (x < width && runs.more) {
                    // a code is one to four nibbles: the run's length, then two bits of colour
                    var code = runs.next()
                    if (code < 0x4) {
                        code = (code shl 4) or runs.next()
                        if (code < 0x10) {
                            code = (code shl 4) or runs.next()
                            if (code < 0x40) code = (code shl 4) or runs.next()
                        }
                    }
                    // no length means the rest of the line
                    val length = minOf(if (code shr 2 == 0) width else code shr 2, width - x)
                    out.fill(greys[code and 3], row + x, row + x + length)
                    x += length
                }
                runs.alignToByte()
            }
        }
        return SubtitleImage(stride, height + PICTURE_MARGIN * 2, out)
    }

    /** The commands of every control sequence, or null if the unit is cut short. */
    private fun readControl(data: ByteArray): Control? {
        fun byte(at: Int) = data[at].toInt() and 0xFF
        fun word(at: Int) = (byte(at) shl 8) or byte(at + 1)
        val control = Control()
        try {
            var sequence = word(2)
            while (true) {
                // a delay, then where the next sequence is (itself, for the last)
                val next = word(sequence + 2)
                var at = sequence + 4
                commands@ while (true) {
                    when (byte(at++)) {
                        FORCED_START, START, STOP -> {}
                        SET_COLOUR -> {
                            nibbles(word(at), control.colours)
                            at += 2
                        }
                        SET_CONTRAST -> {
                            val opacity = nibbles(word(at), IntArray(4))
                            // a fade sets this several times: the most visible is the one to read
                            if (opacity.sum() >= (control.opacity?.sum() ?: 0)) control.opacity = opacity
                            at += 2
                        }
                        SET_AREA -> {
                            control.area = intArrayOf(
                                (byte(at) shl 4) or (byte(at + 1) shr 4), ((byte(at + 1) and 0xF) shl 8) or byte(at + 2),
                                (byte(at + 3) shl 4) or (byte(at + 4) shr 4), ((byte(at + 4) and 0xF) shl 8) or byte(at + 5),
                            )
                            at += 6
                        }
                        SET_PIXEL_DATA -> {
                            control.fields = intArrayOf(word(at), word(at + 2))
                            at += 4
                        }
                        CHANGE_COLOUR_CONTRAST -> at += maxOf(word(at), 2) // its size counts itself
                        else -> break@commands // the end, or a command of unknown length
                    }
                }
                if (next <= sequence) return control
                sequence = next
            }
        } catch (e: IndexOutOfBoundsException) {
            return null
        }
    }

    /** The four nibbles of [word], which are for pixel values 3, 2, 1 and 0 in that order. */
    private fun nibbles(word: Int, into: IntArray): IntArray {
        for (value in 0..3) into[value] = (word shr (4 * value)) and 0xF
        return into
    }

    private class Nibbles(private val data: ByteArray, start: Int) {
        private var at = start * 2
        val more get() = at < data.size * 2

        /** The next four bits, or 0 past the end. */
        fun next(): Int {
            if (!more) return 0
            val byte = data[at / 2].toInt()
            val nibble = if (at % 2 == 0) (byte shr 4) and 0xF else byte and 0xF
            at++
            return nibble
        }

        fun alignToByte() {
            at += at % 2
        }
    }

    private fun parsePalette(setup: ByteArray): IntArray? {
        val line = String(setup, Charsets.UTF_8).lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("palette:") } ?: return null
        val colours = line.removePrefix("palette:").split(',').mapNotNull { it.trim().toIntOrNull(16) }
        if (colours.size < 16) return null
        // RGB, weighed as BT.601 does
        return IntArray(16) {
            val rgb = colours[it]
            (299 * (rgb shr 16 and 0xFF) + 587 * (rgb shr 8 and 0xFF) + 114 * (rgb and 0xFF) + 500) / 1000
        }
    }

    private companion object {
        const val FORCED_START = 0x00
        const val START = 0x01
        const val STOP = 0x02
        const val SET_COLOUR = 0x03
        const val SET_CONTRAST = 0x04
        const val SET_AREA = 0x05
        const val SET_PIXEL_DATA = 0x06
        const val CHANGE_COLOUR_CONTRAST = 0x07
        const val MAX_PIXELS = 4096L * 2304
    }
}
