package app.mizune.subs

/**
 * The kinds of picture subtitle that can be read: what Matroska and media servers call each, and
 * how much of the start of a block its timing needs when the block is on a server.
 */
internal enum class PictureCodec(val matroskaId: String, private val serverNames: Set<String>, val headLength: Int) {
    /** The composition, the palette and the object's size come first. */
    Pgs("S_HDMV/PGS", setOf("pgs", "pgssub", "hdmv_pgs_subtitle"), 2048),

    /** A block's own time and duration are all that's needed. */
    VobSub("S_VOBSUB", setOf("vobsub", "dvdsub", "dvd_subtitle"), 0),

    /** The page and region compositions come first, then the colours and the objects. */
    Dvb("S_DVBSUB", setOf("dvb", "dvbsub", "dvb_subtitle"), 2048);

    /** The decoder for a track whose CodecPrivate is [setup]. */
    fun decoder(setup: ByteArray?): PictureDecoder = when (this) {
        Pgs -> PgsDecoder
        VobSub -> VobSubDecoder(setup)
        Dvb -> DvbDecoder
    }

    companion object {
        fun ofMatroska(codecId: String) = entries.firstOrNull { it.matroskaId == codecId }

        fun ofServer(codec: String) = entries.firstOrNull { codec.lowercase() in it.serverNames }
    }
}
