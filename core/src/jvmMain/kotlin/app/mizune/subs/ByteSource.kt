package app.mizune.subs

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.TreeMap
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** Bytes that can be read from any place: a file, or a video on a server. */
interface ByteSource {
    val size: Long

    /** Puts bytes from [position] into [into] and returns how many, which may be fewer than fit; -1 at the end. */
    fun read(position: Long, into: ByteBuffer): Int

    /** Says which parts are about to be read, so they can be fetched together. */
    fun prefetch(ranges: List<LongRange>) {}
}

internal class FileSource(private val channel: FileChannel) : ByteSource {
    override val size: Long = channel.size()

    override fun read(position: Long, into: ByteBuffer): Int {
        var read = 0
        while (into.hasRemaining()) {
            val n = channel.read(into, position + read)
            if (n <= 0) break
            read += n
        }
        return read
    }
}

/** The server didn't answer a request for part of a file with that part; [status] is what it did answer. */
class RangeNotHonoured(val status: Int) : IOException("Asked for part of the video, the server answered HTTP $status")

/** Reading the subtitles would have taken more of the video than allowed. */
class RangeBudgetExceeded : IOException("The subtitles can't be read without downloading too much of the video")

/**
 * Parts of the file at [url], read with HTTP range requests carrying [headers] (which aren't sent
 * to another host on a redirect). Nothing but the part asked for is ever read: an answer that
 * isn't that part is hung up on. Parts that are close together are asked for in one request of at
 * most [maxRequest] bytes, [PARALLEL] requests at a time, and once [budget] bytes or
 * [maxRequests] requests have been asked for the source fails. What's fetched is kept in memory.
 * Used from one thread, apart from [bytes].
 */
class HttpRangeSource(
    private val url: String,
    private val headers: Map<String, String>,
    private val budget: Long = BUDGET,
    private val maxRequest: Int = MAX_REQUEST,
    private val maxRequests: Int = MAX_REQUESTS,
) : ByteSource {
    private val chunks = TreeMap<Long, ByteArray>()
    private var asked = 0L
    private var requests = 0

    @Volatile
    private var total = -1L

    override val size: Long
        get() {
            // the first answer says how long the file is, and its start is wanted anyway
            if (total < 0) keep(0, request(0, WINDOW))
            return total
        }

    override fun read(position: Long, into: ByteBuffer): Int {
        if (position >= size) return -1
        var chunk = covering(position)
        if (chunk == null) {
            keep(position, request(position, minOf(WINDOW.toLong(), size - position).toInt()))
            chunk = covering(position) ?: return -1
        }
        val (start, bytes) = chunk
        val from = (position - start).toInt()
        val n = minOf(into.remaining(), bytes.size - from)
        into.put(bytes, from, n)
        return n
    }

    override fun prefetch(ranges: List<LongRange>) {
        val length = size
        val missing = ranges.mapNotNull { range ->
            var start = range.first.coerceAtLeast(0)
            val end = minOf(range.last + 1, length)
            while (start < end) {
                val (at, bytes) = covering(start) ?: break
                start = at + bytes.size
            }
            if (start < end) start until end else null
        }.sortedBy { it.first }
        val joined = mutableListOf<LongRange>()
        for (range in missing) {
            val last = joined.lastOrNull()
            val end = if (last == null) 0L else maxOf(last.last, range.last)
            if (last != null && range.first - last.last <= GAP && end - last.first < maxRequest) {
                joined[joined.lastIndex] = last.first..end
            } else {
                joined += range
            }
        }
        val pieces = joined.flatMap { range ->
            (range.first..range.last step maxRequest.toLong()).map { it to minOf(maxRequest.toLong(), range.last - it + 1).toInt() }
        }
        if (pieces.size <= 1) {
            pieces.forEach { (at, n) -> keep(at, request(at, n)) }
            return
        }
        val pool = Executors.newFixedThreadPool(PARALLEL) { Thread(it, "subtitle-ranges").apply { isDaemon = true } }
        try {
            val answers = pieces.map { (at, n) -> at to pool.submit(Callable { request(at, n) }) }
            for ((at, answer) in answers) {
                try {
                    keep(at, answer.get())
                } catch (e: ExecutionException) {
                    throw e.cause as? IOException ?: IOException(e.cause)
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /** Just these bytes, fetched now and not kept. May be called from any thread. */
    fun bytes(position: Long, length: Int): ByteArray {
        val out = ByteArray(length)
        var done = 0
        while (done < length) {
            val part = request(position + done, minOf(maxRequest, length - done))
            if (part.isEmpty()) throw IOException("The video ends before its subtitles do")
            part.copyInto(out, done)
            done += part.size
        }
        return out
    }

    private fun keep(position: Long, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val there = chunks[position]
        if (there == null || there.size < bytes.size) chunks[position] = bytes
    }

    /** The kept chunk holding [position], and where it starts. */
    private fun covering(position: Long): Pair<Long, ByteArray>? {
        var entry = chunks.floorEntry(position)
        // chunks can overlap, so an earlier one may reach further than a later one
        while (entry != null && position - entry.key < maxOf(maxRequest, WINDOW)) {
            if (position < entry.key + entry.value.size) return entry.key to entry.value
            entry = chunks.lowerEntry(entry.key)
        }
        return null
    }

    @Synchronized
    private fun spend(length: Int) {
        asked += length
        requests++
        if (asked > budget || requests > maxRequests) throw RangeBudgetExceeded()
    }

    /** [length] bytes from [position], or fewer at the end of the file. */
    private fun request(position: Long, length: Int): ByteArray {
        spend(length)
        val last = position + length - 1
        val connection = connect("bytes=$position-$last")
        var complete = false
        try {
            val status = connection.responseCode
            val given = if (status == 206) RANGE.matchEntire(connection.getHeaderField("Content-Range").orEmpty().trim()) else null
            val (start, end, whole) = given?.destructured ?: throw RangeNotHonoured(status)
            if (start.toLong() != position || end.toLong() != minOf(last, whole.toLong() - 1)) throw RangeNotHonoured(status)
            total = whole.toLong()
            val bytes = ByteArray((end.toLong() - position + 1).toInt())
            connection.inputStream.use { input ->
                var done = 0
                while (done < bytes.size) {
                    val n = input.read(bytes, done, bytes.size - done)
                    if (n < 0) throw IOException("The server's answer stopped short")
                    done += n
                }
                // the end of the answer, so the connection can be used again
                complete = input.read() < 0
            }
            return bytes
        } finally {
            // closes the connection with whatever else the server had to send still unread
            if (!complete) connection.disconnect()
        }
    }

    private fun connect(range: String): HttpURLConnection {
        val origin = URL(url)
        var target = origin
        var redirects = 0
        while (true) {
            val connection = target.openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            // Android would otherwise ask for gzip
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Range", range)
            if (target.protocol == origin.protocol && target.host == origin.host && target.port == origin.port) {
                for ((name, value) in headers) connection.setRequestProperty(name, value)
            }
            val location = connection.getHeaderField("Location")
            if (connection.responseCode !in 300..399 || location == null || redirects++ == 5) return connection
            connection.disconnect()
            target = URL(target, location)
        }
    }

    companion object {
        /** What's fetched when something is read that wasn't asked for ahead. */
        const val WINDOW = 16 * 1024
        private const val GAP = 4 * 1024
        private const val MAX_REQUEST = 1 shl 20
        private const val PARALLEL = 4
        private const val BUDGET = 64L shl 20
        private const val MAX_REQUESTS = 50_000
        private val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
    }
}
