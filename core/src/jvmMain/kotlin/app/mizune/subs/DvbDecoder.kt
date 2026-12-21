package app.mizune.subs

/**
 * DVB subtitles (ETSI EN 300 743). A block is a display set of segments. The page composition
 * places regions, each region composition gives a region its size, its colour table (CLUT) and the
 * objects in it, and each object is a run-length-encoded picture of 2, 4 or 8 bits a pixel, drawn
 * into its regions. All of these last for an "epoch", so drawing a line replays the blocks since
 * its epoch began. The display definition segment only says where on the screen the page goes,
 * which doesn't matter once the picture is cropped to what's drawn. Objects made of characters or
 * coded progressively aren't read.
 */
internal object DvbDecoder : PictureDecoder {
    private const val SYNC = 0x0F
    private const val PAGE = 0x10
    private const val REGION = 0x11
    private const val CLUT = 0x12
    private const val OBJECT = 0x13
    private const val MAX_PIXELS = 4096L * 2304

    private class Placed(val id: Int, val x: Int, val y: Int)

    private class Region {
        var width = 0
        var height = 0
        var depth = 8
        var clut = 0
        var objects = listOf<Placed>()

        /** Pseudo-colours, once something is to be drawn. */
        var pixels: ByteArray? = null
    }

    /** The colour tables of one CLUT family, each entry a luma (0–255) over an alpha. */
    private class Colours {
        val two = IntArray(4) { defaultTwo(it) }
        val four = IntArray(16) { defaultFour(it) }
        val eight = IntArray(256) { defaultEight(it) }

        fun table(depth: Int) = when (depth) {
            2 -> two
            4 -> four
            else -> eight
        }
    }

    /** A page composition: [epochStart] if nothing before this block is needed to draw it. */
    private class Page(val epochStart: Boolean, val timeout: Int, val regions: List<Placed>) {
        /** Only the start of the block was given, and it shows something that isn't in that start. */
        var unseen = false
    }

    private class State {
        val regions = HashMap<Int, Region>()
        val cluts = HashMap<Int, Colours>()

        /** A fingerprint of each object's data, to tell a redraw of the same line from a new one. */
        val objectHashes = HashMap<Int, Int>()

        fun clear() {
            regions.clear()
            cluts.clear()
            objectHashes.clear()
        }
    }

    /**
     * From the compositions alone. A page that shows the same objects in the same places as the
     * line before it (broadcasts repeat theirs) extends that line.
     */
    override fun lines(blocks: List<PictureBlock>): List<LineSpan> {
        val state = State()
        val lines = mutableListOf<LineSpan>()
        var epochStart = 0
        var lastKey: String? = null
        for ((index, block) in blocks.withIndex()) {
            val page = apply(block.head, state, draw = false, partial = block.partial) ?: continue
            if (page.epochStart) epochStart = index
            val shown = page.regions.filter { state.regions[it.id]?.objects?.isNotEmpty() == true }
            val last = lines.lastOrNull()
            if (shown.isEmpty() && !page.unseen) {
                if (last != null) last.end = minOf(last.end, block.start)
                lastKey = null
                continue
            }
            var end = shownUntil(blocks, index)
            if (page.timeout > 0) end = minOf(end, block.start + page.timeout)
            val key = shown.joinToString(";") { region ->
                "${region.id}@${region.x},${region.y}:" +
                    state.regions.getValue(region.id).objects.joinToString { "${it.id}@${it.x},${it.y}:${state.objectHashes[it.id]}" }
            }
            if (last != null && key == lastKey && !page.unseen && block.start - last.end < 0.25) {
                last.end = maxOf(last.end, end)
            } else {
                lines += LineSpan(block.start, end, epochStart, index)
            }
            lastKey = key
        }
        return lines.filter { it.end > it.start }
    }

    override fun render(blocks: List<PictureBlock>, line: LineSpan): SubtitleImage? {
        val state = State()
        var page: Page? = null
        for (i in line.epochStart..line.block) {
            page = apply(blocks[i].data, state, draw = true) ?: page
        }
        return page?.let { draw(it.regions, state) }
    }

    /**
     * Applies one block's segments to [state], drawing objects into their regions if [draw], and
     * returns its page composition, if it has one. [partial] data is only the start of a block.
     */
    private fun apply(data: ByteArray, state: State, draw: Boolean, partial: Boolean = false): Page? {
        var page: Page? = null
        val composed = HashSet<Int>()
        val defined = HashSet<Int>()
        // the segments may still have a PES packet's two bytes of data identifier in front
        var pos = if (data.size > 2 && data[0] == 0x20.toByte()) 2 else 0
        while (pos + 6 <= data.size && data[pos] == SYNC.toByte()) {
            val type = data[pos + 1].toInt() and 0xFF
            val size = u16(data, pos + 4)
            val at = pos + 6
            val end = at + size
            if (end > data.size) {
                // the start of an object that was cut off: enough to tell one picture from another
                if (partial && type == OBJECT && at + 2 <= data.size) {
                    val id = u16(data, at)
                    state.objectHashes[id] = data.copyOfRange(at, data.size).contentHashCode()
                    defined += id
                }
                break
            }
            when (type) {
                PAGE -> if (size >= 2) {
                    // state 0 changes the page before; 1 and 2 send everything the page needs again
                    val restarts = (data[at + 1].toInt() shr 2) and 3 != 0
                    if (restarts) state.clear()
                    val regions = (at + 2..end - 6 step 6).map { Placed(u8(data, it), u16(data, it + 2), u16(data, it + 4)) }
                    page = Page(restarts, u8(data, at), regions)
                }
                REGION -> if (size >= 10) {
                    composed += u8(data, at)
                    compose(data, at, end, state, draw)
                }
                CLUT -> if (draw && size >= 2) define(data, at, end, state.cluts.getOrPut(u8(data, at)) { Colours() })
                OBJECT -> if (size >= 3) {
                    val id = u16(data, at)
                    defined += id
                    state.objectHashes[id] = data.copyOfRange(at, end).contentHashCode()
                    if (draw) drawObject(data, at, end, id, state)
                }
            }
            pos = end
        }
        if (partial) {
            page?.let { p ->
                p.unseen = p.regions.any { placed ->
                    val region = state.regions[placed.id]
                    when {
                        // its composition is past the start given, or was never sent
                        region == null -> true
                        // a page that starts afresh composes every region it shows
                        placed.id !in composed -> p.epochStart
                        // (a clearing page composes its regions with no objects, so they're not unseen)
                        else -> region.objects.any { it.id !in defined }
                    }
                }
            }
        }
        return page
    }

    private fun compose(data: ByteArray, at: Int, end: Int, state: State, draw: Boolean) {
        val region = state.regions.getOrPut(u8(data, at)) { Region() }
        val fill = u8(data, at + 1) and 0x08 != 0
        val width = u16(data, at + 2)
        val height = u16(data, at + 4)
        if (width != region.width || height != region.height) region.pixels = null
        region.width = width
        region.height = height
        region.depth = when ((u8(data, at + 6) shr 2) and 7) {
            1 -> 2
            2 -> 4
            else -> 8
        }
        region.clut = u8(data, at + 7)
        val objects = mutableListOf<Placed>()
        var p = at + 10
        while (p + 6 <= end) {
            val id = u16(data, p)
            val type = u8(data, p + 2) shr 6
            val provider = (u8(data, p + 2) shr 4) and 3
            // only bitmaps sent in the stream; a character takes two more bytes
            if (type == 0 && provider == 0) objects += Placed(id, u16(data, p + 2) and 0x0FFF, u16(data, p + 4) and 0x0FFF)
            p += if (type == 1 || type == 2) 8 else 6
        }
        // with no fill and no objects listed, what's in the region stays
        if (fill || objects.isNotEmpty()) region.objects = objects
        if (!draw || width.toLong() * height > MAX_PIXELS) return
        val created = region.pixels == null
        val pixels = region.pixels ?: ByteArray(width * height).also { region.pixels = it }
        if (fill || created) {
            val background = when (region.depth) {
                2 -> (u8(data, at + 9) shr 2) and 3
                4 -> u8(data, at + 9) shr 4
                else -> u8(data, at + 8)
            }
            pixels.fill(background.toByte())
        }
    }

    private fun define(data: ByteArray, at: Int, end: Int, colours: Colours) {
        var p = at + 2
        while (p + 4 <= end) {
            val entry = u8(data, p)
            val flags = u8(data, p + 1)
            val luma: Int
            val transparency: Int
            if (flags and 1 != 0) {
                if (p + 6 > end) return
                luma = u8(data, p + 2)
                transparency = u8(data, p + 5)
                p += 6
            } else {
                // six bits of Y, four each of Cr and Cb, two of T
                luma = u8(data, p + 2) and 0xFC
                transparency = (u8(data, p + 3) and 3) shl 6
                p += 4
            }
            // a Y of zero means fully transparent
            val colour = if (luma == 0) 0 else (fullRange(luma) shl 8) or (255 - transparency)
            if (flags and 0x80 != 0 && entry < 4) colours.two[entry] = colour
            if (flags and 0x40 != 0 && entry < 16) colours.four[entry] = colour
            if (flags and 0x20 != 0) colours.eight[entry] = colour
        }
    }

    private fun drawObject(data: ByteArray, at: Int, end: Int, id: Int, state: State) {
        val coding = (u8(data, at + 2) shr 2) and 3
        if (coding != 0 || end - at < 7) return
        val keepOne = u8(data, at + 2) and 2 != 0
        val top = at + 7 until minOf(at + 7 + u16(data, at + 3), end)
        val bottomLength = u16(data, at + 5)
        // no bottom field means the top one serves for both
        val bottom = if (bottomLength == 0) top else top.last + 1 until minOf(top.last + 1 + bottomLength, end)
        for (region in state.regions.values) {
            val pixels = region.pixels ?: continue
            for (placed in region.objects) {
                if (placed.id != id) continue
                drawField(data, top, region, pixels, placed.x, placed.y, keepOne)
                drawField(data, bottom, region, pixels, placed.x, placed.y + 1, keepOne)
            }
        }
    }

    /** One field's pixel-data sub-blocks, which draw every other line from [startY]. */
    private fun drawField(data: ByteArray, field: IntRange, region: Region, pixels: ByteArray, startX: Int, startY: Int, keepOne: Boolean) {
        // what a shallower code string's colours stand for in a deeper region, until it says otherwise
        val twoToFour = intArrayOf(0x0, 0x7, 0x8, 0xF)
        val twoToEight = intArrayOf(0x00, 0x77, 0x88, 0xFF)
        val fourToEight = IntArray(16) { it * 0x11 }
        val bits = Bits(data, field.first, field.last + 1)
        var x = startX
        var y = startY

        fun put(depth: Int, code: Int, length: Int) {
            // the "non-modifying colour" leaves what's under it
            if (!(keepOne && code == 1) && y < region.height) {
                val colour = when {
                    depth == region.depth -> code
                    depth == 2 && region.depth == 4 -> twoToFour[code]
                    depth == 2 -> twoToEight[code]
                    depth == 4 && region.depth == 8 -> fourToEight[code]
                    region.depth == 4 -> code shr 4
                    // to two bits: the top bit, then whether any of the next three is set
                    else -> {
                        val nibble = if (depth == 8) code shr 4 else code
                        (nibble shr 2 and 2) or (if (nibble and 7 != 0) 1 else 0)
                    }
                }
                val from = y * region.width
                if (x < region.width) pixels.fill(colour.toByte(), from + x, from + minOf(x + length, region.width))
            }
            x += length
        }

        while (bits.more) {
            when (bits.read(8)) {
                0x10 -> twoBitString(bits) { code, length -> put(2, code, length) }
                0x11 -> fourBitString(bits) { code, length -> put(4, code, length) }
                0x12 -> eightBitString(bits) { code, length -> put(8, code, length) }
                0x20 -> for (i in 0 until 4) twoToFour[i] = bits.read(4)
                0x21 -> for (i in 0 until 4) twoToEight[i] = bits.read(8)
                0x22 -> for (i in 0 until 16) fourToEight[i] = bits.read(8)
                0xF0 -> {
                    x = startX
                    y += 2
                }
                else -> return
            }
        }
    }

    private inline fun twoBitString(bits: Bits, run: (code: Int, length: Int) -> Unit) {
        while (bits.more) {
            val code = bits.read(2)
            when {
                code != 0 -> run(code, 1)
                bits.read(1) == 1 -> {
                    val length = bits.read(3) + 3
                    run(bits.read(2), length)
                }
                bits.read(1) == 1 -> run(0, 1)
                else -> when (bits.read(2)) {
                    0 -> break
                    1 -> run(0, 2)
                    2 -> {
                        val length = bits.read(4) + 12
                        run(bits.read(2), length)
                    }
                    else -> {
                        val length = bits.read(8) + 29
                        run(bits.read(2), length)
                    }
                }
            }
        }
        bits.alignToByte()
    }

    private inline fun fourBitString(bits: Bits, run: (code: Int, length: Int) -> Unit) {
        while (bits.more) {
            val code = bits.read(4)
            when {
                code != 0 -> run(code, 1)
                bits.read(1) == 0 -> {
                    val length = bits.read(3)
                    if (length == 0) break
                    run(0, length + 2)
                }
                bits.read(1) == 0 -> {
                    val length = bits.read(2) + 4
                    run(bits.read(4), length)
                }
                else -> when (bits.read(2)) {
                    0 -> run(0, 1)
                    1 -> run(0, 2)
                    2 -> {
                        val length = bits.read(4) + 9
                        run(bits.read(4), length)
                    }
                    else -> {
                        val length = bits.read(8) + 25
                        run(bits.read(4), length)
                    }
                }
            }
        }
        bits.alignToByte()
    }

    private inline fun eightBitString(bits: Bits, run: (code: Int, length: Int) -> Unit) {
        while (bits.more) {
            val code = bits.read(8)
            if (code != 0) {
                run(code, 1)
                continue
            }
            val repeated = bits.read(1) == 1
            val length = bits.read(7)
            if (repeated) {
                run(bits.read(8), length)
            } else {
                if (length == 0) break
                run(0, length)
            }
        }
    }

    /** The page's regions as one picture, cropped to what isn't transparent. */
    private fun draw(page: List<Placed>, state: State): SubtitleImage? {
        class Shown(val x: Int, val y: Int, val region: Region, val pixels: ByteArray, val colours: IntArray) {
            fun colour(px: Int, py: Int) = colours[pixels[py * region.width + px].toInt() and (colours.size - 1)]
        }
        val shown = page.mapNotNull { placed ->
            val region = state.regions[placed.id] ?: return@mapNotNull null
            val pixels = region.pixels ?: return@mapNotNull null
            Shown(placed.x, placed.y, region, pixels, (state.cluts[region.clut] ?: Colours()).table(region.depth))
        }
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        for (s in shown) {
            for (y in 0 until s.region.height) {
                for (x in 0 until s.region.width) {
                    if (s.colour(x, y) and 0xFF == 0) continue
                    left = minOf(left, s.x + x)
                    top = minOf(top, s.y + y)
                    right = maxOf(right, s.x + x)
                    bottom = maxOf(bottom, s.y + y)
                }
            }
        }
        if (right < 0) return null
        val width = right - left + 1 + PICTURE_MARGIN * 2
        val height = bottom - top + 1 + PICTURE_MARGIN * 2
        if (width > 8000 || height > 8000) return null
        val out = ByteArray(width * height) { 0xFF.toByte() }
        for (s in shown) {
            for (y in maxOf(0, top - s.y) until minOf(s.region.height, bottom - s.y + 1)) {
                for (x in maxOf(0, left - s.x) until minOf(s.region.width, right - s.x + 1)) {
                    val colour = s.colour(x, y)
                    val at = (s.y + y - top + PICTURE_MARGIN) * width + s.x + x - left + PICTURE_MARGIN
                    out[at] = ink(colour shr 8, colour and 0xFF)
                }
            }
        }
        return SubtitleImage(width, height, out)
    }

    // The tables in force until a CLUT definition changes them (clause 10), as a luma over an alpha.

    /** [red], [green] and [blue] in thousandths of full, and [alpha] 0–255. */
    private fun colour(red: Int, green: Int, blue: Int, alpha: Int = 255): Int =
        (((299 * red + 587 * green + 114 * blue) * 255 + 500_000) / 1_000_000 shl 8) or alpha

    private fun defaultTwo(entry: Int): Int = when (entry) {
        0 -> 0
        1 -> colour(1000, 1000, 1000)
        2 -> colour(0, 0, 0)
        else -> colour(500, 500, 500)
    }

    private fun defaultFour(entry: Int): Int {
        if (entry == 0) return 0
        val full = if (entry < 8) 1000 else 500
        fun part(bit: Int) = if (entry and bit != 0) full else 0
        return colour(part(1), part(2), part(4))
    }

    private fun defaultEight(entry: Int): Int {
        // the entry's bits as the standard numbers them, b1 the first
        fun bit(n: Int) = (entry shr (8 - n)) and 1
        fun mix(low: Int, high: Int, lowPart: Int, highPart: Int) = bit(low) * lowPart + bit(high) * highPart
        fun parts(lowPart: Int, highPart: Int, base: Int, alpha: Int) = colour(
            base + mix(8, 4, lowPart, highPart),
            base + mix(7, 3, lowPart, highPart),
            base + mix(6, 2, lowPart, highPart),
            alpha,
        )
        return when {
            entry == 0 -> 0
            // 75% transparent
            entry < 8 -> colour(bit(8) * 1000, bit(7) * 1000, bit(6) * 1000, 64)
            bit(1) == 0 -> parts(333, 667, 0, if (bit(5) == 0) 255 else 128)
            bit(5) == 0 -> parts(167, 333, 500, 255)
            else -> parts(167, 333, 0, 255)
        }
    }

    private class Bits(private val data: ByteArray, start: Int, private val end: Int) {
        private var at = start * 8
        val more get() = at < end * 8

        /** The next [count] bits, zeros past the end. */
        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                val bit = if (more) (data[at / 8].toInt() shr (7 - at % 8)) and 1 else 0
                value = (value shl 1) or bit
                at++
            }
            return value
        }

        fun alignToByte() {
            at = (at + 7) / 8 * 8
        }
    }

    private fun u8(data: ByteArray, at: Int) = data[at].toInt() and 0xFF
    private fun u16(data: ByteArray, at: Int) = (u8(data, at) shl 8) or u8(data, at + 1)
}
