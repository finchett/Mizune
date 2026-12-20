package app.mizune.servers

/**
 * What the apps need from a media server, whichever kind it is. Every call but [account] goes to
 * the server and blocks, so keep them off the UI thread. They throw [ServerException].
 */
interface MediaServer {
    val account: ServerAccount

    /** Whether the server can be reached and still accepts the token. Doesn't throw. */
    fun check(): ServerStatus

    /** The user's libraries that can hold videos. */
    fun libraries(): List<ServerItem>

    /** Everything directly inside a library, folder, show or season. */
    fun children(parent: ServerItem): List<ServerItem>

    fun item(id: String): ServerItem

    /** The server's own continue watching list. */
    fun resume(): List<ServerItem>

    /** The episode the server would have the user watch next in a show. */
    fun nextUp(seriesId: String): ServerItem?

    fun playback(itemId: String): Playback

    /** Whether [subtitleText] gives the text of tracks inside a video. If not, they're read from the file. */
    val givesEmbeddedText: Boolean get() = true

    /**
     * The text of one of [playback]'s tracks, or null where there is none to fetch: a picture track,
     * or one the kind of server can't give the text of.
     */
    fun subtitleText(playback: Playback, track: RemoteSubtitle): SubtitleText?

    /**
     * The server's own preview pictures of [playback]'s video, the size nearest [width] pixels where
     * it has several, or null if it hasn't made any.
     */
    fun previews(playback: Playback, width: Int): ServerPreviews? = null

    /** The item's picture, at most [maxWidth] pixels wide, or null if it has none. */
    fun image(itemId: String, maxWidth: Int): ByteArray?

    fun reportStart(playback: Playback, positionSeconds: Double)

    fun reportProgress(playback: Playback, positionSeconds: Double, paused: Boolean)

    fun reportStopped(playback: Playback, positionSeconds: Double)

    /** Marks a video watched or unwatched; unwatched also clears where the user stopped. */
    fun setPlayed(itemId: String, played: Boolean)

    /** Asks the server to forget the token. */
    fun signOut()
}
