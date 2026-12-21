package app.mizune.servers

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A server's top level: what its libraries hold, and its own continue watching list. */
class ServerHome(val items: List<ServerItem>, val resume: List<ServerItem>)

/**
 * What each account's server last listed, kept in [dir] so that its cards are there at the next
 * start even if the server can't be reached. A file holds only what [ServerItem] carries: no
 * addresses and no tokens.
 */
class ServerListings(private val dir: File) {
    class Kept(
        val home: ServerHome?,
        /** What's inside each place that was listed, by its id. */
        val children: Map<String, List<ServerItem>>,
        /** Items asked for by themselves, by their ids. */
        val items: Map<String, ServerItem>,
    )

    /** What was kept for [account], or null if there's nothing that can be read or it was another user's. */
    fun read(account: ServerAccount): Kept? = runCatching {
        val json = JSONObject(fileOf(account.id).readText())
        if (json.getString("server") != account.serverId || json.getString("user") != account.userId) return null
        val home = json.optJSONObject("home")?.let {
            ServerHome(list(it.getJSONArray("items")), list(it.getJSONArray("resume")))
        }
        val children = json.getJSONObject("children")
        val items = json.getJSONObject("items")
        Kept(
            home,
            // keys(), as Android's JSONObject has no keySet()
            children.keys().asSequence().associateWith { list(children.getJSONArray(it)) },
            items.keys().asSequence().associateWith { item(items.getJSONObject(it)) },
        )
    }.getOrNull()

    /** Writes the whole of what's kept for [account], unless it's what's there already. */
    fun write(account: ServerAccount, kept: Kept) {
        val json = JSONObject().put("server", account.serverId).put("user", account.userId)
        kept.home?.let { json.put("home", JSONObject().put("items", array(it.items)).put("resume", array(it.resume))) }
        json.put("children", JSONObject().also { to -> kept.children.forEach { (id, list) -> to.put(id, array(list)) } })
        json.put("items", JSONObject().also { to -> kept.items.forEach { (id, item) -> to.put(id, json(item)) } })
        val text = json.toString()
        val file = fileOf(account.id)
        if (file.isFile && file.readText() == text) return
        dir.mkdirs()
        val temp = File.createTempFile("listing", ".tmp", dir)
        try {
            temp.writeText(text)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun delete(accountId: String) {
        fileOf(accountId).delete()
    }

    private fun fileOf(accountId: String) = File(dir, "$accountId.json")

    private fun array(items: List<ServerItem>) = JSONArray().also { array -> items.forEach { array.put(json(it)) } }

    private fun list(array: JSONArray) = (0 until array.length()).map { item(array.getJSONObject(it)) }

    // a null is left out
    private fun json(item: ServerItem) = JSONObject()
        .put("id", item.id)
        .put("type", item.type.name)
        .put("name", item.name)
        .put("seriesId", item.seriesId)
        .put("seriesName", item.seriesName)
        .put("seasonId", item.seasonId)
        .put("seasonName", item.seasonName)
        .put("episode", item.episodeIndex)
        .put("season", item.seasonIndex)
        .put("runtime", item.runtime)
        .put("position", item.position)
        .put("played", item.played)
        .put("episodes", item.episodes)
        .put("watchedEpisodes", item.watchedEpisodes)
        .put("imageTag", item.imageTag)
        .put("year", item.year)
        .put("providerIds", item.providerIds.takeIf { it.isNotEmpty() }?.let(::JSONObject))
        .put("holds", item.holds?.name)

    private fun item(json: JSONObject): ServerItem {
        fun string(key: String) = if (json.has(key)) json.getString(key) else null
        fun int(key: String) = if (json.has(key)) json.getInt(key) else null
        return ServerItem(
            id = json.getString("id"),
            type = ItemType.valueOf(json.getString("type")),
            name = json.getString("name"),
            seriesId = string("seriesId"),
            seriesName = string("seriesName"),
            seasonId = string("seasonId"),
            seasonName = string("seasonName"),
            episodeIndex = int("episode"),
            seasonIndex = int("season"),
            runtime = if (json.has("runtime")) json.getDouble("runtime") else null,
            position = json.getDouble("position"),
            played = json.getBoolean("played"),
            episodes = int("episodes"),
            watchedEpisodes = int("watchedEpisodes"),
            imageTag = string("imageTag"),
            year = int("year"),
            providerIds = json.optJSONObject("providerIds")?.let { ids -> ids.keys().asSequence().associateWith(ids::getString) }.orEmpty(),
            holds = string("holds")?.let(ItemType::valueOf),
        )
    }
}
