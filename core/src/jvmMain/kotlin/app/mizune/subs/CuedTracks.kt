package app.mizune.subs

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/** A subtitle track as a media server lists it: [position] is its place among the file's tracks, from 0. */
class WantedTrack(val position: Int, val codec: String, val language: String?)

/** What [MatroskaSubtitleExtractor.extractCued] or [Mp4SubtitleExtractor.extractWanted] made of one [WantedTrack]. */
sealed class CuedTrack {
    class Text(val track: SubtitleTrack) : CuedTrack()

    class Picture(val index: PictureIndex) : CuedTrack()

    /** The file's index lists none of the track's blocks, so they can't be found without reading it all. */
    object Uncued : CuedTrack()

    /** The file isn't what the server says it is, or doesn't have that track where the server says. */
    object Unreadable : CuedTrack()
}

/** A picture track's lines and where its pictures are in the file, read without the pictures. */
class PictureIndex internal constructor(
    val name: String,
    val language: String?,
    private val codec: PictureCodec,
    private val setup: ByteArray?,
    private val compression: Long?,
    private val settings: ByteArray?,
    private val blocks: List<Entry>,
    private val lines: List<LineSpan>,
) {
    /** A block's times, and where its data is. [head] is its start, there only until the lines are worked out. */
    internal class Entry(val start: Double, val end: Double, val position: Long, val length: Int, val head: ByteArray? = null)

    /** The track, with each block's data fetched by [read] (position, length) when a line needs it. */
    fun open(read: (Long, Int) -> ByteArray): ImageSubtitleTrack = ImageSubtitleTrack(
        name,
        language,
        blocks.map { entry ->
            PictureBlock(entry.start, entry.end) {
                MatroskaSubtitleExtractor.decodeBlock(compression, settings, read(entry.position, entry.length))
                    ?: throw IOException("Unreadable picture block")
            }
        },
        codec.decoder(setup),
        onDemand = true,
        timing = lines,
    )

    internal fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("language", language ?: JSONObject.NULL)
        .put("codec", codec.name)
        .put("setup", setup?.let { Base64.getEncoder().encodeToString(it) } ?: JSONObject.NULL)
        .put("compression", compression ?: JSONObject.NULL)
        .put("settings", settings?.let { Base64.getEncoder().encodeToString(it) } ?: JSONObject.NULL)
        .put("blocks", JSONArray().also { array ->
            for (b in blocks) {
                array.put(JSONArray().put(b.start).put(if (b.end.isNaN()) JSONObject.NULL else b.end).put(b.position).put(b.length))
            }
        })
        .put("lines", JSONArray().also { array ->
            for (l in lines) array.put(JSONArray().put(l.start).put(l.end).put(l.epochStart).put(l.block))
        })

    internal companion object {
        fun fromJson(json: JSONObject): PictureIndex {
            val blocks = json.getJSONArray("blocks")
            val lines = json.getJSONArray("lines")
            return PictureIndex(
                name = json.getString("name"),
                language = if (json.isNull("language")) null else json.getString("language"),
                codec = PictureCodec.valueOf(json.getString("codec")),
                setup = if (json.isNull("setup")) null else Base64.getDecoder().decode(json.getString("setup")),
                compression = if (json.isNull("compression")) null else json.getLong("compression"),
                settings = if (json.isNull("settings")) null else Base64.getDecoder().decode(json.getString("settings")),
                blocks = List(blocks.length()) { i ->
                    val b = blocks.getJSONArray(i)
                    Entry(b.getDouble(0), if (b.isNull(1)) Double.NaN else b.getDouble(1), b.getLong(2), b.getInt(3))
                },
                lines = List(lines.length()) { i ->
                    val l = lines.getJSONArray(i)
                    LineSpan(l.getDouble(0), l.getDouble(1), l.getInt(2), l.getInt(3))
                },
            )
        }
    }
}
