package app.mizune.subs

import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReferenceArray

/** One Matroska block of a picture track: a PGS display set's segments, say, and when it shows. */
class PictureBlock private constructor(
    val start: Double,
    val end: Double,
    known: ByteArray?,
    /** Whether [head] may be only the start of the data. */
    internal val partial: Boolean,
    load: () -> ByteArray,
) {
    constructor(start: Double, end: Double, data: ByteArray) : this(start, end, data, false, { data })

    /** Data fetched by [load] the first time it's wanted. */
    constructor(start: Double, end: Double, load: () -> ByteArray) : this(start, end, null, false, load)

    /** A block known only by its [head], for working out timing. */
    internal constructor(start: Double, end: Double, head: ByteArray, partial: Boolean) :
        this(start, end, head, partial, { head })

    val data: ByteArray by lazy(load)

    internal val head: ByteArray by lazy { known ?: data }
}

/**
 * An image subtitle track (PGS, VobSub or DVB): its lines' timing is known at once, their text only by OCR.
 * The [decoder] is the one for the kind of pictures its blocks hold.
 * An [onDemand] track's blocks are fetched from somewhere as they're needed, so only the lines near
 * the one being watched are read.
 */
class ImageSubtitleTrack internal constructor(
    val name: String,
    val language: String?,
    val blocks: List<PictureBlock>,
    private val decoder: PictureDecoder,
    internal val onDemand: Boolean,
    timing: List<LineSpan>?,
) {
    constructor(name: String, language: String?, blocks: List<PictureBlock>) :
        this(name, language, blocks, PgsDecoder, onDemand = false, timing = null)

    internal val lines: List<LineSpan> by lazy { timing ?: decoder.lines(blocks) }

    /** Two tracks can have the same name and cue count, even with different languages. */
    fun cacheKey(video: String, model: String): String =
        "$video|$model|${SubtitleFiles.codeForTag(language)}|$name|$lineCount"

    /** How many lines it shows, without decoding any pictures. */
    val lineCount: Int get() = lines.size

    /** Line [index] as a picture, ready for OCR. */
    fun image(index: Int): SubtitleImage? = decoder.render(blocks, lines[index])
}

/**
 * A subtitle picture, ready for OCR: 8-bit grey, dark text on white, one byte per pixel
 * ([width] bytes a row). The outline most subtitles have merges into the background.
 */
class SubtitleImage(val width: Int, val height: Int, val pixels: ByteArray)

/** Pixels of white margin around each picture; OCR reads text touching the edge badly. */
const val PICTURE_MARGIN = 12

/** How dark a pixel of [luma] (0–255) and [alpha] is drawn: as it would look on black, inverted. */
internal fun ink(luma: Int, alpha: Int): Byte = (255 - luma * alpha / 255).toByte()

/** A BT.601 luma, which runs from 16 to 235, as 0–255. */
internal fun fullRange(luma: Int): Int = ((luma - 16) * 255 / 219).coerceIn(0, 255)

/** Reads the text in one [SubtitleImage]; set up for one language. Used from one thread. */
interface TextRecognizer : AutoCloseable {
    fun read(image: SubtitleImage): String
    override fun close() {}
}

/** Where a picture track's text is kept between viewings. */
interface LineStore {
    /** The text read so far, one entry a line (null for unread), or null if nothing is stored. */
    fun load(): List<String?>?
    fun save(texts: List<String?>)
}

/** A [LineStore] in a JSON file. */
class FileLineStore(private val file: File) : LineStore {
    override fun load(): List<String?>? = runCatching {
        if (!file.isFile) return null
        val array = JSONArray(file.readText())
        List(array.length()) { if (array.isNull(it)) null else array.getString(it) }
    }.getOrNull()

    override fun save(texts: List<String?>) {
        val array = JSONArray()
        texts.forEach { array.put(it ?: org.json.JSONObject.NULL) }
        val partial = File(file.path + ".part")
        partial.writeText(array.toString())
        partial.renameTo(file)
    }
}

/**
 * The text of a picture track, read a line at a time on a background thread: the lines asked for
 * with [want] first (the one on screen and a few after it), then the rest in order from there, so
 * after one viewing the whole track is read and stored. An on-demand track stops after the lines
 * asked for. [cues] is a live view: a line's text is "" until it has been read, and [onRead] is
 * told as each one is.
 */
actual class PictureLines(
    private val track: ImageSubtitleTrack,
    private val newRecognizer: () -> TextRecognizer,
    private val store: LineStore? = null,
) : AutoCloseable {
    private val lines = track.lines
    private val language = SubtitleFiles.codeForTag(track.language)
    private val texts = AtomicReferenceArray<String?>(lines.size)
    private val read = AtomicInteger()
    private val urgent = LinkedBlockingDeque<Int>()
    @Volatile private var fillFrom = 0
    @Volatile private var lastWanted = -1
    @Volatile private var running = true
    private var worker: Thread? = null

    /** Called on the reading thread with each line's index once its text is in [cues]. */
    @Volatile var onRead: ((Int) -> Unit)? = null

    init {
        store?.load()?.takeIf { it.size == lines.size }?.forEachIndexed { i, text ->
            if (text != null) { texts.set(i, text); read.incrementAndGet() }
        }
    }

    val cues: List<Cue> = object : AbstractList<Cue>() {
        override val size get() = lines.size
        override fun get(index: Int) = lines[index].let { Cue(it.start, it.end, texts.get(index) ?: "") }
    }

    val readCount: Int get() = read.get()
    val isComplete: Boolean get() = read.get() == lines.size

    /** Starts reading in the background, from the first line until something is [want]ed. */
    @Synchronized
    fun start() {
        if (worker != null || isComplete) return
        worker = Thread(::work, "ocr ${track.name}").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    /** Reads line [index] and the [ahead] after it before anything else. Cheap to call often. */
    fun want(index: Int, ahead: Int = LOOKAHEAD) {
        if (index < 0 || index == lastWanted) return
        lastWanted = index
        fillFrom = index
        urgent.clear()
        for (i in index..minOf(index + ahead, lines.lastIndex)) if (texts.get(i) == null) urgent.add(i)
    }

    /** [want] for the line showing at [time], or the next to come. */
    fun wantAt(time: Double) {
        val i = lines.indexOfFirst { it.end > time }
        if (i >= 0) want(i)
    }

    override fun close() {
        running = false
        worker?.interrupt()
    }

    private fun work() {
        val recognizer = runCatching(newRecognizer).getOrElse { return }
        try {
            var sinceSave = 0
            while (running) {
                var next = urgent.pollFirst()
                if (next == null) {
                    if (!track.onDemand) {
                        next = nextUnread() ?: break
                    } else {
                        if (isComplete) break
                        if (sinceSave > 0) { save(); sinceSave = 0 }
                        next = try { urgent.takeFirst() } catch (_: InterruptedException) { break }
                    }
                }
                if (texts.get(next) != null) continue
                val text = try {
                    track.image(next)?.let { ImageSubtitles.clean(recognizer.read(it), language) }.orEmpty()
                } catch (e: IOException) {
                    continue // its picture couldn't be fetched: tried again when next asked for
                } catch (e: Exception) {
                    ""
                }
                // closed mid-read: a recognizer that waits (Android's) was interrupted, so the
                // line wasn't really read and mustn't be kept as empty
                if (!running) break
                texts.set(next, text)
                read.incrementAndGet()
                onRead?.invoke(next)
                if (++sinceSave >= SAVE_EVERY) { save(); sinceSave = 0 }
            }
        } finally {
            recognizer.close()
            save()
        }
    }

    /** The first unread line from where the viewer is, wrapping round to the start. */
    private fun nextUnread(): Int? {
        val from = fillFrom.coerceIn(0, maxOf(lines.size - 1, 0))
        for (i in from until lines.size) if (texts.get(i) == null) return i
        for (i in 0 until from) if (texts.get(i) == null) return i
        return null
    }

    private fun save() {
        runCatching { store?.save(List(lines.size) { texts.get(it) }) }
    }

    companion object {
        /** Lines read ahead of the one on screen, so they're ready before they show. */
        const val LOOKAHEAD = 4
        private const val SAVE_EVERY = 25
    }
}

object ImageSubtitles {
    /** A video can have an explicit picture track in a previously selected language. */
    fun languages(defaults: List<String>, choice: (String) -> String?): List<String> {
        val saved = listOf("primary", "secondary").mapNotNull { role ->
            val key = choice(role)?.takeIf { it.startsWith("picture/") } ?: return@mapNotNull null
            SubtitleFiles.codeForTag(key.removePrefix("picture/").substringBefore('/', ""))
        }
        return (defaults + saved).distinct()
    }

    /** The default for the bundled ML Kit recogniser. Desktop supplies its own catalogue. */
    private val MODELS = mapOf("en" to "eng", "ja" to "jpn")

    /** Whether a media server's picture track in [codec] is of a kind that can be read. */
    fun reads(codec: String): Boolean = PictureCodec.ofServer(codec) != null

    /** The OCR model for a language code ("ja" -> "jpn"), or null if none is bundled. */
    fun model(code: String): String? = MODELS[code]

    /** The model for [track]'s language, or null if none is bundled. */
    fun model(track: ImageSubtitleTrack): String? = SubtitleFiles.codeForTag(track.language)?.let(::model)

    /**
     * Discover picture tracks that match the requested languages and have no matching text track.
     * Include models available for download, so the player can offer them before starting OCR.
     */
    fun tracksToRead(
        text: List<SubtitleTrack>,
        images: List<ImageSubtitleTrack>,
        languages: List<String>,
        supports: (String) -> Boolean = { model(it) != null },
    ) =
        images.filter { image ->
            val code = SubtitleFiles.codeForTag(image.language) ?: return@filter false
            code in languages && supports(code) && image.lineCount > 0 &&
                text.none { SubtitleFiles.isLanguage(it, code) }
        }

    /** [track] as a subtitle track whose text fills in as [PictureLines] reads it; call [PictureLines.start]. */
    fun open(track: ImageSubtitleTrack, newRecognizer: () -> TextRecognizer, store: LineStore?): SubtitleTrack {
        val lines = PictureLines(track, newRecognizer, store)
        return SubtitleTrack("${track.name} (OCR)", track.language, lines.cues, lines)
    }

    private val LONE_I = Regex("(?<![^\\s\"(\\[-])[|l](?=[\\s'’,.!?]|$)")

    private val CJK = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー・、。「」『』！？…（）]")

    /** Tidies OCR output: no blank lines, and none of the spaces Tesseract puts between Japanese characters. */
    fun clean(text: String, japanese: Boolean): String = clean(text, if (japanese) "ja" else "en")

    fun clean(text: String, language: String?): String = text.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { line ->
            // a lone "|" (Tesseract) or "l" (ML Kit) is the usual misreading of the word "I"
            if (language == "en") line.replace(Regex("\\s+"), " ").replace(LONE_I, "I")
            else if (language != "ja" && language != "zh") line
            else buildString {
                line.forEachIndexed { i, c ->
                    val drop = c.isWhitespace() &&
                        (CJK.matches(line.getOrElse(i - 1) { ' ' }.toString()) || CJK.matches(line.getOrElse(i + 1) { ' ' }.toString()))
                    if (!drop) append(c)
                }
            }
        }
}

/** A line of a picture track: when it shows, and the blocks that draw it (replayed from [epochStart]). */
internal class LineSpan(val start: Double, var end: Double, val epochStart: Int, val block: Int)

/** How one kind of picture subtitle is timed and drawn. */
internal interface PictureDecoder {
    /** The lines a track shows, found without decoding any pictures. */
    fun lines(blocks: List<PictureBlock>): List<LineSpan>

    /** Line [line] drawn as a picture, or null if there is nothing to draw. */
    fun render(blocks: List<PictureBlock>, line: LineSpan): SubtitleImage?
}

/** When the picture in block [index] goes, if nothing clears it first: its end, or what comes next. */
internal fun shownUntil(blocks: List<PictureBlock>, index: Int): Double {
    val block = blocks[index]
    val next = blocks.getOrNull(index + 1)?.start ?: (block.start + 5)
    return minOf(if (block.end.isNaN()) next else minOf(block.end, next), block.start + 10)
}

/**
 * Blu-ray PGS: each display set is a run of segments (composition, window, palette, object,
 * end), and objects are run-length-encoded pictures indexed into a YCbCr+alpha palette. Objects
 * and palettes last for an "epoch", so drawing a line replays the blocks since its epoch began.
 */
internal object PgsDecoder : PictureDecoder {
    private const val PDS = 0x14
    private const val ODS = 0x15
    private const val PCS = 0x16

    private class Placement(val objectId: Int, val x: Int, val y: Int, val crop: IntArray?)

    private class PgsObject(var width: Int = 0, var height: Int = 0, val rle: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream())

    /**
     * What a block's composition says: [placements] empty means it clears the screen. [unseen] means
     * only the start of the block was given, and it draws an object that isn't in that start.
     */
    private class Composition(val epochStart: Boolean, val paletteId: Int, val placements: List<Placement>) {
        var unseen = false
    }

    private class State {
        val palettes = HashMap<Int, IntArray>()
        val objects = HashMap<Int, PgsObject>()
        /** A fingerprint of each object's pixels, to tell a redraw of the same line from a new one. */
        val objectHashes = HashMap<Int, Int>()
    }

    /**
     * The lines a track shows, from composition timing alone. A display set that puts the same
     * pictures in the same place as the line before it (a fade, a palette change) extends that line.
     */
    override fun lines(blocks: List<PictureBlock>): List<LineSpan> {
        val state = State()
        val lines = mutableListOf<LineSpan>()
        var epochStart = 0
        var lastKey: String? = null
        for ((index, block) in blocks.withIndex()) {
            val composition = apply(block.head, state, decodeObjects = false, partial = block.partial) ?: continue
            if (composition.epochStart) epochStart = index
            val last = lines.lastOrNull()
            if (composition.placements.isEmpty()) {
                if (last != null) last.end = minOf(last.end, block.start)
                lastKey = null
                continue
            }
            // on screen until the next display set replaces or clears it
            val end = shownUntil(blocks, index)
            val key = composition.placements.joinToString(";") { "${it.objectId}@${it.x},${it.y}:${state.objectHashes[it.objectId]}" }
            if (last != null && key == lastKey && !composition.unseen && block.start - last.end < 0.25) {
                last.end = maxOf(last.end, end)
            } else {
                lines += LineSpan(block.start, end, epochStart, index)
            }
            lastKey = key
        }
        return lines.filter { it.end > it.start }
    }

    /** Line [line] drawn as a picture, by replaying its epoch's blocks. */
    override fun render(blocks: List<PictureBlock>, line: LineSpan): SubtitleImage? {
        val state = State()
        var composition: Composition? = null
        for (i in line.epochStart..line.block) {
            val c = apply(blocks[i].data, state, decodeObjects = true)
            if (i == line.block) composition = c
        }
        val c = composition ?: return null
        return draw(c.placements, state.objects, state.palettes[c.paletteId] ?: return null)
    }

    /** Applies one block's segments to [state]; returns its composition, if it has one. */
    private fun apply(data: ByteArray, state: State, decodeObjects: Boolean, partial: Boolean = false): Composition? {
        var composition: Composition? = null
        val defined = HashSet<Int>()
        var pos = 0
        while (pos + 3 <= data.size) {
            val type = data[pos].toInt() and 0xFF
            val size = u16(data, pos + 1)
            val at = pos + 3
            if (at + size > data.size) {
                // the start of an object that was cut off: its size tells one picture from another
                if (partial && type == ODS && at + 11 <= data.size) {
                    val id = u16(data, at)
                    state.objectHashes[id] = data.copyOfRange(at + 3, data.size).contentHashCode()
                    defined += id
                }
                break
            }
            when (type) {
                PCS -> if (size >= 11) {
                    val epochStart = data[at + 7].toInt() and 0x80 != 0
                    if (epochStart) { state.palettes.clear(); state.objects.clear(); state.objectHashes.clear() }
                    val count = data[at + 10].toInt() and 0xFF
                    var p = at + 11
                    val placements = List(count) {
                        val objectId = u16(data, p)
                        val cropped = data[p + 3].toInt() and 0x80 != 0
                        val x = u16(data, p + 4)
                        val y = u16(data, p + 6)
                        val crop = if (cropped) intArrayOf(u16(data, p + 8), u16(data, p + 10), u16(data, p + 12), u16(data, p + 14)) else null
                        p += if (cropped) 16 else 8
                        Placement(objectId, x, y, crop)
                    }
                    composition = Composition(epochStart, data[at + 9].toInt() and 0xFF, placements)
                }
                PDS -> if (decodeObjects) {
                    val palette = state.palettes.getOrPut(data[at].toInt() and 0xFF) { IntArray(256) }
                    var p = at + 2
                    while (p + 5 <= at + size) {
                        val entry = data[p].toInt() and 0xFF
                        val luma = data[p + 1].toInt() and 0xFF
                        val alpha = data[p + 4].toInt() and 0xFF
                        palette[entry] = (luma shl 8) or alpha
                        p += 5
                    }
                }
                ODS -> {
                    val id = u16(data, at)
                    val first = data[at + 3].toInt() and 0x80 != 0
                    val from = if (first) at + 11 else at + 4
                    defined += id
                    val payloadHash = data.copyOfRange(from, at + size).contentHashCode()
                    state.objectHashes[id] = if (first) payloadHash else 31 * (state.objectHashes[id] ?: 0) + payloadHash
                    if (decodeObjects) {
                        val obj = if (first) PgsObject().also { state.objects[id] = it } else state.objects[id]
                        if (obj != null) {
                            if (first) {
                                obj.width = u16(data, at + 7)
                                obj.height = u16(data, at + 9)
                            }
                            obj.rle.write(data, from, at + size - from)
                        }
                    }
                }
            }
            pos = at + size
        }
        if (partial) composition?.let { c -> c.unseen = c.placements.any { it.objectId !in defined } }
        return composition
    }

    private fun draw(placements: List<Placement>, objects: Map<Int, PgsObject>, palette: IntArray): SubtitleImage? {
        val shown = placements.mapNotNull { p -> objects[p.objectId]?.takeIf { it.width > 0 && it.height > 0 }?.let { p to it } }
        if (shown.isEmpty()) return null
        // each placement's visible rectangle, in screen coordinates
        val rects = shown.map { (p, obj) ->
            val c = p.crop
            if (c == null) intArrayOf(p.x, p.y, obj.width, obj.height) else intArrayOf(p.x, p.y, c[2], c[3])
        }
        val left = rects.minOf { it[0] }
        val top = rects.minOf { it[1] }
        val width = rects.maxOf { it[0] + it[2] } - left + PICTURE_MARGIN * 2
        val height = rects.maxOf { it[1] + it[3] } - top + PICTURE_MARGIN * 2
        if (width > 8000 || height > 8000) return null
        val out = ByteArray(width * height) { 0xFF.toByte() }
        shown.forEachIndexed { i, (p, obj) ->
            val indices = decodeRle(obj.rle.toByteArray(), obj.width, obj.height)
            val (cropX, cropY) = p.crop?.let { it[0] to it[1] } ?: (0 to 0)
            val rect = rects[i]
            for (y in 0 until rect[3]) {
                val sy = y + cropY
                if (sy >= obj.height) break
                val row = (rect[1] - top + PICTURE_MARGIN + y) * width + (rect[0] - left + PICTURE_MARGIN)
                for (x in 0 until rect[2]) {
                    val sx = x + cropX
                    if (sx >= obj.width) break
                    val entry = palette[indices[sy * obj.width + sx].toInt() and 0xFF]
                    out[row + x] = ink(fullRange((entry shr 8) and 0xFF), entry and 0xFF)
                }
            }
        }
        return SubtitleImage(width, height, out)
    }

    /** PGS run-length encoding into palette indices, [width] × [height]. */
    fun decodeRle(rle: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height)
        var pos = 0
        var x = 0
        var y = 0
        fun next() = if (pos < rle.size) rle[pos++].toInt() and 0xFF else 0
        while (pos < rle.size && y < height) {
            val first = next()
            var run: Int
            var color = 0
            if (first != 0) {
                run = 1
                color = first
            } else {
                val flags = next()
                if (flags == 0) { // end of line
                    x = 0
                    y++
                    continue
                }
                run = flags and 0x3F
                if (flags and 0x40 != 0) run = (run shl 8) or next()
                if (flags and 0x80 != 0) color = next()
            }
            val base = y * width
            repeat(run) {
                if (x < width) out[base + x] = color.toByte()
                x++
            }
        }
        return out
    }

    private fun u16(data: ByteArray, at: Int) = ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
}
