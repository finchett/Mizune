package app.mizune.desktop

import app.mizune.servers.ItemType
import app.mizune.servers.MediaServer
import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.Playback
import app.mizune.servers.RemoteSubtitle
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerStatus
import app.mizune.servers.ServerUnreachable
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.prefs.Preferences
import javax.imageio.ImageIO

/** A picture for a made-up video: a two-colour sky, the colours taken from [name]. */
internal fun artwork(name: String, width: Int = 480, height: Int = 270): ByteArray {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val hue = (name.hashCode() and 0xffff) / 65536f
    image.createGraphics().apply {
        paint = GradientPaint(0f, 0f, Color.getHSBColor(hue, 0.55f, 0.45f), 0f, height.toFloat(), Color.getHSBColor(hue + 0.12f, 0.45f, 0.8f))
        fillRect(0, 0, width, height)
        color = Color.getHSBColor(hue, 0.4f, 0.18f)
        fillRect(0, height * 3 / 4, width, height - height * 3 / 4)
        fillRect(width / 5, height / 2, width / 9, height / 3)
        dispose()
    }
    return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
}

/** A media server held in memory: a library of shows and one of films, all made up. */
internal class FakeMediaServer(override val account: ServerAccount) : MediaServer {
    @Volatile var status = ServerStatus.Ok
    val played = CopyOnWriteArrayList<Pair<String, Boolean>>()
    val images = CopyOnWriteArrayList<String>()
    private val contents = LinkedHashMap<String, MutableList<ServerItem>>()
    private val going = mutableListOf<ServerItem>()

    private fun add(parent: String, item: ServerItem) = item.also { contents.getOrPut(parent) { mutableListOf() }.add(it) }

    /** A show with [seasons] of so many episodes each, the first [watched] of them played. */
    fun show(name: String, vararg seasons: Int, watched: Int = 0) {
        val show = add(
            "shows",
            ServerItem(name, ItemType.Show, name, imageTag = "1", episodes = seasons.sum(), watchedEpisodes = watched.coerceAtMost(seasons.sum())),
        )
        var before = 0
        seasons.forEachIndexed { s, count ->
            val season = add(show.id, ServerItem("$name/${s + 1}", ItemType.Season, "Season ${s + 1}", seasonIndex = s + 1, imageTag = "1"))
            for (e in 1..count) {
                add(
                    season.id,
                    ServerItem(
                        "${season.id}/$e", ItemType.Episode, TITLES[(before + e - 1) % TITLES.size], seriesId = show.id,
                        seriesName = name, seasonId = season.id, episodeIndex = e, seasonIndex = s + 1, runtime = 1440.0,
                        played = before + e <= watched, imageTag = "1",
                    ),
                )
            }
            before += count
        }
    }

    /** Says that the show [name] is from [year]. */
    fun redate(name: String, year: Int) {
        contents.getValue("shows").replaceAll { if (it.id == name) it.copy(year = year) else it }
    }

    fun film(name: String) {
        add("films", ServerItem(name, ItemType.Film, name, runtime = 5400.0, imageTag = "1"))
    }

    /** Leaves [episode] of [season] of [show] stopped [position] seconds in. */
    fun stopAt(show: String, season: Int, episode: Int, position: Double) {
        val list = contents.getValue("$show/$season")
        list[episode - 1] = list[episode - 1].copy(position = position)
        going += list[episode - 1]
    }

    private fun answering() {
        if (status == ServerStatus.Unreachable) throw ServerUnreachable()
    }

    override fun check() = status

    override fun libraries(): List<ServerItem> {
        answering()
        return listOf(
            ServerItem("shows", ItemType.Folder, "Shows", holds = ItemType.Show),
            ServerItem("films", ItemType.Folder, "Films", holds = ItemType.Film),
        )
    }

    override fun children(parent: ServerItem): List<ServerItem> {
        answering()
        return contents[parent.id].orEmpty().toList()
    }

    override fun item(id: String) = contents.values.flatten().first { it.id == id }

    override fun resume(): List<ServerItem> {
        answering()
        return going.toList()
    }

    override fun image(itemId: String, maxWidth: Int): ByteArray {
        answering()
        images += itemId
        return artwork(itemId, maxWidth, maxWidth * 9 / 16)
    }

    override fun setPlayed(itemId: String, played: Boolean) {
        this.played += itemId to played
        for (list in contents.values) list.replaceAll { if (it.id == itemId) it.copy(played = played, position = 0.0) else it }
    }

    override fun nextUp(seriesId: String): ServerItem? = null
    override fun playback(itemId: String): Playback = error("not played in these tests")
    override fun subtitleText(playback: Playback, track: RemoteSubtitle) = null
    override fun reportStart(playback: Playback, positionSeconds: Double) = Unit
    override fun reportProgress(playback: Playback, positionSeconds: Double, paused: Boolean) = Unit
    override fun reportStopped(playback: Playback, positionSeconds: Double) = Unit
    override fun signOut() = Unit

    private companion object {
        val TITLES = listOf(
            "The First Train", "A Letter on the Hill", "Evening Calm", "No Stamp", "Fair Weather", "The Coast Road",
            "Return to Sender", "The Night Window", "Last Delivery",
        )
    }
}

/**
 * A made-up library folder and a signed-in [FakeMediaServer], with settings of their own. "Show
 * Name" is in both places, the folder with its first [LOCAL_EPISODES] episodes.
 */
internal class ServerFixture(private val node: String) : AutoCloseable {
    val dir: File = java.nio.file.Files.createTempDirectory("mizune-servers").toFile()
    val root = File(dir, "Videos")
    val account = ServerAccount("one", ServerKind.Jellyfin, "Home server", "server-1", listOf("http://192.0.2.1:8096"), "user-1", "aki")
    val server = FakeMediaServer(account)
    val settings: Settings
    private val secrets = MemoryServerSecrets()
    val app: DesktopApp

    /** The app over this fixture's folders and settings, as another launch would have it. */
    fun launch(): DesktopApp = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), settings, secrets) { of, _, _ ->
        if (of.id == account.id) server else FakeMediaServer(of)
    }

    init {
        fun video(path: String) = File(root, path).apply {
            parentFile.mkdirs()
            writeText(path)
        }
        val episodes = (1..LOCAL_EPISODES).map { video("Show Name/[Group] Show Name - 0$it (1080p).mkv") }
        val others = (1..3).map { video("Paper Planes/Paper Planes - 0$it.mkv") } +
            (1..2).map { video("Neon Way Home/Neon Way Home - 0$it.mkv") }

        server.show("Show Name", 9, watched = 3)
        server.show("Another Show", 6)
        server.show("Station in the Rain", 4, 3, watched = 2)
        server.film("Lighthouse on Wednesday")
        server.stopAt("Show Name", 1, 4, 700.0)
        server.stopAt("Station in the Rain", 1, 3, 900.0)

        Preferences.userRoot().node(node).removeNode()
        settings = Settings(node).apply {
            updateLibraryRoot(root.path)
            updateLargePictures(false)
            (episodes.take(3)).forEach { markWatched(it.absolutePath) }
            savePosition(others.first().absolutePath, 620.0, 1440.0)
        }
        app = launch()
        // frames for the files, which aren't real videos, where Thumbnails keeps them
        val frames = File(dir, "cache/thumbnails").apply { mkdirs() }
        for (file in episodes + others) {
            val name = MessageDigest.getInstance("SHA-1").digest("${file.path}|${file.length()}|${file.lastModified()}".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val picture = artwork(file.parentFile.name + file.name)
            val at = settings.position(file.absolutePath).toLong()
            for (suffix in listOf("", "@$at", "-large@$at", "-large@0")) File(frames, "$name$suffix.jpg").writeBytes(picture)
        }
    }

    /** Signs in to the server and lists its top level; most tests are about its shows [mixed] in with local ones. */
    fun signIn(mixed: Boolean = true) {
        settings.setServerShowsMixed(account.id, mixed)
        app.servers.add(account, "token")
        app.serverLibrary.loadHome(account)
    }

    /** How the server answers from now on. */
    fun answer(status: ServerStatus) {
        server.status = status
        app.servers.check()
    }

    override fun close() {
        Preferences.userRoot().node(node).removeNode()
        dir.deleteRecursively()
    }

    companion object {
        const val LOCAL_EPISODES = 6
    }
}
