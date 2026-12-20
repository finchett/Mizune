package app.mizune.subs

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater

/**
 * Reads the text subtitle tracks (SRT, ASS/SSA, WebVTT) out of a Matroska/WebM file, and with
 * [extractAll] the image (PGS, VobSub and DVB) tracks too, for OCR.
 *
 * Only element headers are read while walking clusters; audio and video frames are skipped
 * by seeking, so a full episode is scanned without reading most of the file.
 *
 * That still reads every block's header, which over HTTP would be a request a frame, so
 * [extractCued] reads only the blocks the file's index (Cues) lists for the tracks asked for.
 */
class MatroskaSubtitleExtractor(private val source: ByteSource) {

    constructor(channel: FileChannel) : this(FileSource(channel))

    private class TrackInfo(
        var number: Long = 0,
        var type: Long = 0,
        var codecId: String = "",
        var language: String = "eng",
        var languageBcp47: String? = null,
        var name: String? = null,
        var compressionAlgo: Long? = null,
        var compressionSettings: ByteArray? = null,
        /** CodecPrivate: what the codec's decoder needs before any block. */
        var setup: ByteArray? = null,
    ) {
        val isTextSubtitle: Boolean
            get() = type == 17L && codecId in TEXT_CODECS

        val pictures: PictureCodec?
            get() = if (type == 17L) PictureCodec.ofMatroska(codecId) else null

        val isImageSubtitle: Boolean
            get() = pictures != null

        val displayLanguage: String
            get() = languageBcp47 ?: language
    }

    private val reader = Reader(source)
    private val order = mutableListOf<TrackInfo>()
    private var timestampScale = 1_000_000L
    private val tracks = mutableMapOf<Long, TrackInfo>()
    private val cues = mutableMapOf<Long, MutableList<Cue>>()
    private val pictureBlocks = mutableMapOf<Long, MutableList<PictureBlock>>()
    private var wantImages = false

    /** The text subtitle tracks. */
    fun extract(): List<SubtitleTrack> = scan(images = false).first

    /** The text subtitle tracks and the image ones, in one pass over the file. */
    fun extractAll(): Pair<List<SubtitleTrack>, List<ImageSubtitleTrack>> = scan(images = true)

    private fun scan(images: Boolean): Pair<List<SubtitleTrack>, List<ImageSubtitleTrack>> {
        wantImages = images
        reader.position = 0
        while (reader.position < reader.size) {
            val id = reader.readId() ?: break
            val size = reader.readSize()
            when (id) {
                ID_SEGMENT -> {
                    val end = if (size < 0) reader.size else reader.position + size
                    parseSegment(end)
                }
                else -> if (size < 0) break else reader.skip(size)
            }
        }

        val text = tracks.values
            .filter { it.isTextSubtitle }
            .sortedBy { it.number }
            .map { track ->
                SubtitleTrack(
                    name = track.name ?: "Track ${track.number}",
                    language = track.displayLanguage,
                    cues = fillMissingEnds(cues[track.number].orEmpty()).normalized(),
                )
            }
        val image = tracks.values
            .filter { it.isImageSubtitle && images }
            .sortedBy { it.number }
            .map { track ->
                ImageSubtitleTrack(
                    name = track.name ?: "Track ${track.number}",
                    language = track.displayLanguage,
                    blocks = pictureBlocks[track.number].orEmpty().sortedBy { it.start },
                    decoder = track.pictures!!.decoder(track.setup),
                    onDemand = false,
                    timing = null,
                )
            }
        return text to image
    }

    private fun isWanted(track: TrackInfo) = track.isTextSubtitle || (wantImages && track.isImageSubtitle)

    private fun parseSegment(end: Long) {
        while (reader.position < end) {
            val elementStart = reader.position
            val id = reader.readId() ?: return
            val size = reader.readSize()
            when (id) {
                ID_INFO -> parseInfo(reader.position + size)
                ID_TRACKS -> {
                    parseTracks(reader.position + size)
                    if (tracks.values.none(::isWanted)) return
                }
                ID_CLUSTER -> parseCluster(if (size < 0) -1 else reader.position + size)
                else -> {
                    if (size < 0) return
                    reader.skip(size)
                }
            }
            if (reader.position <= elementStart) return
        }
    }

    private fun parseInfo(end: Long) {
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            if (id == ID_TIMESTAMP_SCALE) timestampScale = reader.readUInt(size) else reader.skip(size)
        }
    }

    private fun parseTracks(end: Long) {
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            if (id == ID_TRACK_ENTRY) {
                val track = TrackInfo()
                parseTrackEntry(reader.position + size, track)
                tracks[track.number] = track
                order += track
            } else {
                reader.skip(size)
            }
        }
    }

    private fun parseTrackEntry(end: Long, track: TrackInfo) {
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            when (id) {
                ID_TRACK_NUMBER -> track.number = reader.readUInt(size)
                ID_TRACK_TYPE -> track.type = reader.readUInt(size)
                ID_CODEC_ID -> track.codecId = reader.readString(size)
                ID_CODEC_PRIVATE -> track.setup = reader.readBytes(size)
                ID_LANGUAGE -> track.language = reader.readString(size)
                ID_LANGUAGE_BCP47 -> track.languageBcp47 = reader.readString(size)
                ID_NAME -> track.name = reader.readString(size)
                ID_CONTENT_ENCODINGS -> parseContentEncodings(reader.position + size, track)
                else -> reader.skip(size)
            }
        }
    }

    private fun parseContentEncodings(end: Long, track: TrackInfo) {
        // Walks ContentEncoding > ContentCompression; other children are skipped.
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            when (id) {
                ID_CONTENT_ENCODING, ID_CONTENT_COMPRESSION -> {
                    if (track.compressionAlgo == null && id == ID_CONTENT_COMPRESSION) {
                        track.compressionAlgo = 0 // zlib is the default when absent
                    }
                    parseContentEncodings(reader.position + size, track)
                }
                ID_CONTENT_COMP_ALGO -> track.compressionAlgo = reader.readUInt(size)
                ID_CONTENT_COMP_SETTINGS -> track.compressionSettings = reader.readBytes(size)
                else -> reader.skip(size)
            }
        }
    }

    private fun parseCluster(end: Long) {
        var clusterTimestamp = 0L
        while (end < 0 || reader.position < end) {
            if (reader.position >= reader.size) return
            val elementStart = reader.position
            val id = reader.readId() ?: return
            if (end < 0 && id in TOP_LEVEL_IDS) {
                // unknown-size cluster ends at the next top-level element
                reader.position = elementStart
                return
            }
            val size = reader.readSize()
            if (size < 0) return
            when (id) {
                ID_CLUSTER_TIMESTAMP -> clusterTimestamp = reader.readUInt(size)
                ID_SIMPLE_BLOCK -> readBlock(reader.position, size, clusterTimestamp, null)
                ID_BLOCK_GROUP -> readBlockGroup(reader.position + size, clusterTimestamp)
                else -> reader.skip(size)
            }
        }
    }

    /** [at] is the block's time when the index gave it, and [cued] the duration the index gave. */
    private fun readBlockGroup(end: Long, clusterTimestamp: Long, at: Long? = null, cued: Long? = null) {
        var blockPos = -1L
        var blockSize = 0L
        var duration: Long? = null
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            when (id) {
                ID_BLOCK -> {
                    blockPos = reader.position
                    blockSize = size
                    reader.skip(size)
                }
                ID_BLOCK_DURATION -> duration = reader.readUInt(size)
                else -> reader.skip(size)
            }
        }
        if (blockPos >= 0) {
            val resume = reader.position
            readBlock(blockPos, blockSize, clusterTimestamp, duration ?: cued, at)
            reader.position = resume
        }
    }

    private fun readBlock(start: Long, size: Long, clusterTimestamp: Long, duration: Long?, at: Long? = null) {
        val end = start + size
        reader.position = start
        val trackNumber = reader.readSize()
        val track = tracks[trackNumber]
        if (track == null || !isWanted(track)) {
            reader.position = end
            return
        }
        val relativeTimestamp = reader.readInt16()
        val flags = reader.readByte()
        val lacing = (flags shr 1) and 0x3
        if (lacing != 0) {
            reader.position = end
            return
        }
        var data = reader.readBytes(end - reader.position)
        data = decode(track, data) ?: return

        val scale = timestampScale / 1_000_000_000.0
        val startSeconds = (at ?: (clusterTimestamp + relativeTimestamp)) * scale
        val endSeconds = if (duration != null) startSeconds + duration * scale else Double.NaN
        if (track.isImageSubtitle) {
            pictureBlocks.getOrPut(trackNumber) { mutableListOf() }.add(PictureBlock(startSeconds, endSeconds, data))
            return
        }
        val raw = String(data, Charsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n')
        val ass = track.codecId == "S_TEXT/ASS" || track.codecId == "S_TEXT/SSA"
        val text = (if (ass) AssParser.parseBlockText(raw) else SrtParser.parseBlockText(raw)) ?: return
        val sign = ass && AssParser.blockIsSign(raw)
        cues.getOrPut(trackNumber) { mutableListOf() }.add(Cue(startSeconds, endSeconds, text, sign))
    }

    private fun decode(track: TrackInfo, data: ByteArray): ByteArray? =
        decodeBlock(track.compressionAlgo, track.compressionSettings, data)

    // --- Reading through the index ---

    /** Where a block of a track is, as the index has it. Positions are from the segment's data. */
    private class CuePoint(
        val track: Long,
        val time: Long,
        val cluster: Long,
        val relative: Long?,
        val duration: Long?,
    )

    /** A block element: where it starts and ends, and its Block or SimpleBlock's content. */
    private class Located(val start: Long, val end: Long, val content: Long, val contentSize: Long, val group: Boolean)

    private var segmentStart = 0L
    private var segmentEnd = 0L
    private var cuesAt: Long? = null
    private val seeks = mutableListOf<Pair<Long, Long>>()

    /**
     * The tracks in [wanted], in that order, fetching little more than the subtitle blocks: the
     * start of the file, its index, and the blocks the index lists. A picture track's blocks are
     * only read as far as its timing needs. Call it once on an extractor.
     */
    fun extractCued(wanted: List<WantedTrack>): List<CuedTrack> {
        if (!readHeaders()) return wanted.map { CuedTrack.Unreadable }
        val found = wanted.map { want -> order.getOrNull(want.position)?.takeIf { agrees(it, want) } }
        val numbers = found.mapNotNull { it?.number }.toSet()
        val points = if (numbers.isEmpty()) emptyList() else readCues(numbers)
        val located = locate(points)

        wantImages = true
        readBlocks(located.filterKeys { tracks[it.track]?.isImageSubtitle == false })
        val pictures = readPictureHeads(located.filterKeys { tracks[it.track]?.isImageSubtitle == true })

        return found.map { track ->
            when {
                track == null -> CuedTrack.Unreadable
                points.none { it.track == track.number } -> CuedTrack.Uncued
                track.isImageSubtitle -> CuedTrack.Picture(pictureIndex(track, pictures[track.number].orEmpty()))
                else -> CuedTrack.Text(
                    SubtitleTrack(
                        name = track.name ?: "Track ${track.number}",
                        language = track.displayLanguage,
                        cues = fillMissingEnds(cues[track.number].orEmpty()).normalized(),
                    ),
                )
            }
        }
    }

    /** Whether the file's [track] can be the one the server described. */
    private fun agrees(track: TrackInfo, want: WantedTrack): Boolean {
        val codecs = when (want.codec.lowercase()) {
            "srt", "subrip" -> setOf("S_TEXT/UTF8")
            "ass", "ssa" -> setOf("S_TEXT/ASS", "S_TEXT/SSA")
            "vtt", "webvtt" -> setOf("S_TEXT/WEBVTT")
            else -> setOf(PictureCodec.ofServer(want.codec)?.matroskaId ?: return false)
        }
        if (track.type != 17L || track.codecId !in codecs) return false
        val given = SubtitleFiles.codeForTag(want.language) ?: return true
        val own = listOfNotNull(track.language, track.languageBcp47).mapNotNull(SubtitleFiles::codeForTag)
        return own.isEmpty() || given in own
    }

    /** Reads up to the end of Tracks, and finds the index. False if this isn't a Matroska file. */
    private fun readHeaders(): Boolean {
        reader.position = 0
        if (reader.readId() != ID_EBML) return false
        reader.skip(reader.readSize())
        if (reader.readId() != ID_SEGMENT) return false
        val size = reader.readSize()
        segmentStart = reader.position
        segmentEnd = if (size < 0) source.size else minOf(source.size, segmentStart + size)
        var info = false
        while (reader.position < segmentEnd && (order.isEmpty() || cuesPosition() == null)) {
            val start = reader.position
            val id = reader.readId() ?: break
            val length = reader.readSize()
            if (id == ID_CLUSTER || length < 0) break
            val next = reader.position + length
            when (id) {
                ID_SEEK_HEAD -> parseSeekHead(next)
                ID_INFO -> parseInfo(next).also { info = true }
                ID_TRACKS -> parseTracks(next)
                ID_CUES -> cuesAt = start
            }
            reader.position = next
        }
        // whatever wasn't on the way is found through the SeekHead, or through a second one it names
        val followed = mutableSetOf<Long>()
        while (cuesPosition() == null || order.isEmpty()) {
            val another = seeks.firstOrNull { it.first == ID_SEEK_HEAD && followed.add(it.second) } ?: break
            element(another.second, ID_SEEK_HEAD)?.let(::parseSeekHead)
        }
        if (!info) seeks.firstOrNull { it.first == ID_INFO }?.let { element(it.second, ID_INFO)?.let(::parseInfo) }
        if (order.isEmpty()) seeks.firstOrNull { it.first == ID_TRACKS }?.let { element(it.second, ID_TRACKS)?.let(::parseTracks) }
        return order.isNotEmpty()
    }

    private fun cuesPosition(): Long? = cuesAt ?: seeks.firstOrNull { it.first == ID_CUES }?.let { segmentStart + it.second }

    /** Goes to the element [id] at [position] in the segment and returns where it ends, or null if it isn't there. */
    private fun element(position: Long, id: Long): Long? {
        reader.position = segmentStart + position
        if (reader.position >= source.size || reader.readId() != id) return null
        val size = reader.readSize()
        return if (size < 0) null else reader.position + size
    }

    private fun parseSeekHead(end: Long) {
        while (reader.position < end) {
            val id = reader.readId() ?: return
            val size = reader.readSize()
            if (id != ID_SEEK) {
                reader.skip(size)
                continue
            }
            val seekEnd = reader.position + size
            var target = -1L
            var position = -1L
            while (reader.position < seekEnd) {
                val child = reader.readId() ?: return
                val length = reader.readSize()
                when (child) {
                    ID_SEEK_ID -> target = reader.readUInt(length)
                    ID_SEEK_POSITION -> position = reader.readUInt(length)
                    else -> reader.skip(length)
                }
            }
            if (position >= 0) seeks += target to position
        }
    }

    /** The index's entries for the tracks in [numbers]. */
    private fun readCues(numbers: Set<Long>): List<CuePoint> {
        val at = cuesPosition() ?: return emptyList()
        val end = element(at - segmentStart, ID_CUES) ?: return emptyList()
        source.prefetch(listOf(reader.position until end))
        val points = mutableListOf<CuePoint>()
        while (reader.position < end) {
            val id = reader.readId() ?: break
            val size = reader.readSize()
            if (id != ID_CUE_POINT) {
                reader.skip(size)
                continue
            }
            val pointEnd = reader.position + size
            var time = 0L
            val positions = mutableListOf<LongArray>()
            while (reader.position < pointEnd) {
                val child = reader.readId() ?: break
                val length = reader.readSize()
                when (child) {
                    ID_CUE_TIME -> time = reader.readUInt(length)
                    ID_CUE_TRACK_POSITIONS -> positions += parseCuePosition(reader.position + length)
                    else -> reader.skip(length)
                }
            }
            for ((track, cluster, relative, duration) in positions) {
                if (track !in numbers || cluster < 0) continue
                points += CuePoint(track, time, cluster, relative.takeIf { it >= 0 }, duration.takeIf { it >= 0 })
            }
        }
        return points
    }

    /** Track, cluster position, relative position and duration, -1 for any not given. */
    private fun parseCuePosition(end: Long): LongArray {
        val values = longArrayOf(-1, -1, -1, -1)
        while (reader.position < end) {
            val id = reader.readId() ?: break
            val size = reader.readSize()
            val field = when (id) {
                ID_CUE_TRACK -> 0
                ID_CUE_CLUSTER_POSITION -> 1
                ID_CUE_RELATIVE_POSITION -> 2
                ID_CUE_DURATION -> 3
                else -> -1
            }
            if (field < 0) reader.skip(size) else values[field] = reader.readUInt(size)
        }
        return values
    }

    /**
     * Each entry's block element. The index gives its place within the cluster's data, which starts
     * after a size field of one to eight bytes. Rather than fetch every cluster's header for that,
     * each of the eight places is looked at, and the header is read only if not exactly one holds a
     * block of the right track.
     */
    private fun locate(points: List<CuePoint>): Map<CuePoint, Located> {
        source.prefetch(
            points.mapNotNull { point ->
                val relative = point.relative ?: return@mapNotNull null
                val from = segmentStart + point.cluster + CLUSTER_ID_LENGTH + 1 + relative
                from until from + 7 + headLength(point)
            },
        )
        val located = LinkedHashMap<CuePoint, Located>()
        val lost = mutableListOf<CuePoint>()
        for (point in points) {
            val relative = point.relative
            val block = relative?.let {
                val base = segmentStart + point.cluster + CLUSTER_ID_LENGTH + it
                (1..8).mapNotNull { length -> blockAt(base + length, point.track) }.singleOrNull()
                    ?: clusterData(point.cluster)?.let { data -> blockAt(data.first + it, point.track) }
            }
            if (block != null) located[point] = block else lost += point
        }
        for ((cluster, wanted) in lost.groupBy { it.cluster }) located.putAll(walk(cluster, wanted))
        return located
    }

    private fun headLength(point: CuePoint) = tracks[point.track]?.pictures?.headLength ?: TEXT_GUESS

    /** Where the cluster at [position] has its data, and where that ends (-1 if it doesn't say). */
    private fun clusterData(position: Long): Pair<Long, Long>? {
        reader.position = segmentStart + position
        if (reader.position >= source.size || reader.readId() != ID_CLUSTER) return null
        val size = reader.readSize()
        return reader.position to if (size < 0) -1 else reader.position + size
    }

    /** The block element of [track] starting at [position], or null if there isn't one. */
    private fun blockAt(position: Long, track: Long): Located? = try {
        reader.position = position
        val id = if (position < source.size) reader.readId() else null
        if (id != ID_SIMPLE_BLOCK && id != ID_BLOCK_GROUP) {
            null
        } else {
            val size = reader.readSize()
            val end = reader.position + size
            if (size !in 4..MAX_BLOCK || end > source.size) {
                null
            } else if (id == ID_SIMPLE_BLOCK) {
                Located(position, end, reader.position, size, group = false).takeIf { reader.readSize() == track }
            } else {
                var found: Located? = null
                // the Block is first or close to it, past only small elements
                for (child in 0 until 4) {
                    if (reader.position >= end) break
                    val childId = reader.readId() ?: break
                    val length = reader.readSize()
                    if (childId == ID_BLOCK) {
                        val content = reader.position
                        if (length in 4..size && reader.readSize() == track) {
                            found = Located(position, end, content, length, group = true)
                        }
                        break
                    }
                    if (length !in 0..8) break
                    reader.skip(length)
                }
                found
            }
        }
    } catch (e: IllegalStateException) {
        null // not an element
    }

    /** Looks through one cluster's block headers for the entries the index didn't place. */
    private fun walk(cluster: Long, wanted: List<CuePoint>): Map<CuePoint, Located> {
        val (data, end) = clusterData(cluster) ?: return emptyMap()
        val left = wanted.toMutableList()
        val found = LinkedHashMap<CuePoint, Located>()
        var timestamp = 0L
        var position = data
        val limit = if (end < 0) segmentEnd else minOf(end, segmentEnd)
        while (position < limit && left.isNotEmpty()) {
            reader.position = position
            val id = reader.readId() ?: break
            if (end < 0 && id in TOP_LEVEL_IDS) break
            val size = reader.readSize()
            if (size < 0) break
            val next = reader.position + size
            if (id == ID_CLUSTER_TIMESTAMP) {
                timestamp = reader.readUInt(size)
            } else if (id == ID_SIMPLE_BLOCK || id == ID_BLOCK_GROUP) {
                for (track in left.map { it.track }.distinct()) {
                    val block = blockAt(position, track) ?: continue
                    reader.position = block.content
                    reader.readSize()
                    val time = timestamp + reader.readInt16()
                    val point = left.firstOrNull { it.track == track && it.time == time } ?: continue
                    found[point] = block
                    left -= point
                }
            }
            position = next
        }
        return found
    }

    private fun readBlocks(located: Map<CuePoint, Located>) {
        source.prefetch(located.values.map { it.start until it.end })
        for ((point, block) in located) {
            if (block.group) {
                reader.position = block.start
                reader.readId()
                reader.readSize()
                readBlockGroup(block.end, 0, at = point.time, cued = point.duration)
            } else {
                readBlock(block.content, block.contentSize, 0, point.duration, at = point.time)
            }
        }
    }

    /** A picture block's timing, the start of its data and where all of it is. */
    private fun readPictureHeads(located: Map<CuePoint, Located>): Map<Long, List<PictureIndex.Entry>> {
        // (with room for the block's own header before its data)
        source.prefetch(located.map { (point, it) -> it.start until minOf(it.end, it.content + headLength(point) + BLOCK_HEADER) })
        val entries = HashMap<Long, MutableList<PictureIndex.Entry>>()
        val scale = timestampScale / 1_000_000_000.0
        for ((point, block) in located) {
            val track = tracks[point.track] ?: continue
            reader.position = block.content
            reader.readSize()
            reader.readInt16()
            val laced = (reader.readByte() shr 1) and 0x3 != 0
            if (laced) continue
            val data = reader.position
            val length = (block.content + block.contentSize - data).toInt()
            val head = decode(track, reader.readBytes(minOf(length, headLength(point)).toLong())) ?: continue
            // the duration after the Block is fetched only when the index gave none
            var duration = point.duration
            if (duration == null && block.group) {
                reader.position = block.content + block.contentSize
                while (reader.position < block.end) {
                    val id = reader.readId() ?: break
                    val size = reader.readSize()
                    if (id == ID_BLOCK_DURATION) duration = reader.readUInt(size) else reader.skip(size)
                }
            }
            val start = point.time * scale
            val end = duration?.let { start + it * scale } ?: Double.NaN
            entries.getOrPut(point.track) { mutableListOf() }.add(PictureIndex.Entry(start, end, data, length, head))
        }
        return entries
    }

    private fun pictureIndex(track: TrackInfo, entries: List<PictureIndex.Entry>): PictureIndex {
        val sorted = entries.sortedBy { it.start }
        val codec = track.pictures!!
        val lines = codec.decoder(track.setup).lines(
            sorted.map { PictureBlock(it.start, it.end, it.head!!, partial = it.length > codec.headLength) },
        )
        return PictureIndex(
            name = track.name ?: "Track ${track.number}",
            language = track.displayLanguage,
            codec = codec,
            setup = track.setup,
            compression = track.compressionAlgo,
            settings = track.compressionSettings,
            // the starts have done their work
            blocks = sorted.map { PictureIndex.Entry(it.start, it.end, it.position, it.length) },
            lines = lines,
        )
    }

    /** Blocks without a duration last until the next line starts (capped at 10 seconds). */
    private fun fillMissingEnds(list: List<Cue>): List<Cue> {
        val sorted = list.sortedBy { it.start }
        return sorted.mapIndexed { i, cue ->
            if (!cue.end.isNaN()) cue
            else {
                val next = sorted.getOrNull(i + 1)?.start ?: (cue.start + 5)
                cue.copy(end = minOf(next, cue.start + 10))
            }
        }
    }

    /** Small buffered reader over a [ByteSource] with cheap seeking. */
    private class Reader(private val source: ByteSource) {
        val size: Long get() = source.size
        private val buffer: ByteBuffer = ByteBuffer.allocate(8192)
        private var bufferStart = 0L
        private var bufferLength = 0
        var position = 0L

        fun readByte(): Int {
            if (position < bufferStart || position >= bufferStart + bufferLength) fill()
            if (bufferLength <= 0) throw IllegalStateException("unexpected end of file")
            val b = buffer.get((position - bufferStart).toInt()).toInt() and 0xFF
            position++
            return b
        }

        private fun fill() {
            buffer.clear()
            bufferStart = position
            bufferLength = source.read(position, buffer)
        }

        fun skip(n: Long) {
            position += n
        }

        /** Element ID, keeping the length marker bits as Matroska IDs are defined. */
        fun readId(): Long? {
            if (position >= size) return null
            val first = readByte()
            val length = Integer.numberOfLeadingZeros(first) - 23
            if (length !in 1..4) return null
            var value = first.toLong()
            repeat(length - 1) { value = (value shl 8) or readByte().toLong() }
            return value
        }

        /** Variable-size integer with the marker removed; -1 for "unknown size". */
        fun readSize(): Long {
            val first = readByte()
            val length = Integer.numberOfLeadingZeros(first) - 23
            if (length !in 1..8) throw IllegalStateException("invalid element size")
            var value = (first and (0xFF shr length)).toLong()
            var allOnes = value == (0xFF shr length).toLong()
            repeat(length - 1) {
                val b = readByte()
                if (b != 0xFF) allOnes = false
                value = (value shl 8) or b.toLong()
            }
            return if (allOnes) -1 else value
        }

        fun readUInt(n: Long): Long {
            var value = 0L
            repeat(n.toInt()) { value = (value shl 8) or readByte().toLong() }
            return value
        }

        fun readInt16(): Int {
            val value = (readByte() shl 8) or readByte()
            return value.toShort().toInt()
        }

        fun readBytes(n: Long): ByteArray {
            val out = ByteArray(n.toInt())
            for (i in out.indices) out[i] = readByte().toByte()
            return out
        }

        fun readString(n: Long): String = String(readBytes(n), Charsets.UTF_8).trimEnd(' ')
    }

    companion object {
        private val TEXT_CODECS = setOf("S_TEXT/UTF8", "S_TEXT/ASS", "S_TEXT/SSA", "S_TEXT/WEBVTT")

        /** How much of a text block is fetched before its length is known; most are shorter. */
        private const val TEXT_GUESS = 96
        private const val MAX_BLOCK = 8L shl 20
        /** The most a block's track number, time and flags take. */
        private const val BLOCK_HEADER = 11
        private const val CLUSTER_ID_LENGTH = 4

        private const val ID_EBML = 0x1A45DFA3L
        private const val ID_SEGMENT = 0x18538067L
        private const val ID_SEEK_HEAD = 0x114D9B74L
        private const val ID_SEEK = 0x4DBBL
        private const val ID_SEEK_ID = 0x53ABL
        private const val ID_SEEK_POSITION = 0x53ACL
        private const val ID_CUES = 0x1C53BB6BL
        private const val ID_CUE_POINT = 0xBBL
        private const val ID_CUE_TIME = 0xB3L
        private const val ID_CUE_TRACK_POSITIONS = 0xB7L
        private const val ID_CUE_TRACK = 0xF7L
        private const val ID_CUE_CLUSTER_POSITION = 0xF1L
        private const val ID_CUE_RELATIVE_POSITION = 0xF0L
        private const val ID_CUE_DURATION = 0xB2L
        private const val ID_INFO = 0x1549A966L
        private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
        private const val ID_TRACKS = 0x1654AE6BL
        private const val ID_TRACK_ENTRY = 0xAEL
        private const val ID_TRACK_NUMBER = 0xD7L
        private const val ID_TRACK_TYPE = 0x83L
        private const val ID_CODEC_ID = 0x86L
        private const val ID_CODEC_PRIVATE = 0x63A2L
        private const val ID_LANGUAGE = 0x22B59CL
        private const val ID_LANGUAGE_BCP47 = 0x22B59DL
        private const val ID_NAME = 0x536EL
        private const val ID_CONTENT_ENCODINGS = 0x6D80L
        private const val ID_CONTENT_ENCODING = 0x6240L
        private const val ID_CONTENT_COMPRESSION = 0x5034L
        private const val ID_CONTENT_COMP_ALGO = 0x4254L
        private const val ID_CONTENT_COMP_SETTINGS = 0x4255L
        private const val ID_CLUSTER = 0x1F43B675L
        private const val ID_CLUSTER_TIMESTAMP = 0xE7L
        private const val ID_SIMPLE_BLOCK = 0xA3L
        private const val ID_BLOCK_GROUP = 0xA0L
        private const val ID_BLOCK = 0xA1L
        private const val ID_BLOCK_DURATION = 0x9BL

        private val TOP_LEVEL_IDS = setOf(
            ID_CLUSTER, ID_INFO, ID_TRACKS,
            0x1C53BB6BL, // Cues
            0x1254C367L, // Tags
            0x1043A770L, // Chapters
            0x1941A469L, // Attachments
            0x114D9B74L, // SeekHead
        )

        /** A block's data as it was before the track's compression; a start of it gives a start. */
        internal fun decodeBlock(algorithm: Long?, settings: ByteArray?, data: ByteArray): ByteArray? =
            when (algorithm) {
                null -> data
                0L -> inflate(data)
                3L -> (settings ?: ByteArray(0)) + data
                else -> null
            }

        private fun inflate(data: ByteArray): ByteArray? {
            val inflater = Inflater()
            return try {
                inflater.setInput(data)
                val out = ByteArrayOutputStream(data.size * 4)
                val buffer = ByteArray(4096)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buffer)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            } catch (e: Exception) {
                null
            } finally {
                inflater.end()
            }
        }
    }
}
