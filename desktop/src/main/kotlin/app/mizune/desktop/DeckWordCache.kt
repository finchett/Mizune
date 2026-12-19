package app.mizune.desktop

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

/** Keep just the last complete vocabulary. Never write connection details or note ids to disk. */
internal class DeckWordCache(dir: File, url: String, decks: Set<String>, mapping: Any, private val matureOnly: Boolean) {
    private val file = File(dir, "deck-words.json")
    private val key = JSONArray().put(url).put(JSONArray(decks.sorted())).put(mapping.toString()).put(matureOnly)
        .toString().let { Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }

    fun read(highlight: Boolean): DeckWords? = runCatching {
        val data = JSONObject(file.readText())
        if (data.getString("key") != key) return null
        fun words(name: String): Set<String> {
            val array = data.getJSONArray(name)
            return (0 until array.length()).mapTo(mutableSetOf()) { array.getString(it) }
        }
        val all = words("all")
        val known = if (matureOnly) words("mature") else all
        DeckWords(all, known.takeIf { highlight }, known) { emptyList() }
    }.getOrNull()

    fun write(words: DeckWords) {
        // A failed cache write must leave live Anki results usable.
        runCatching {
            val data = JSONObject().put("key", key).put("all", JSONArray(words.all))
            if (matureOnly) data.put("mature", JSONArray(words.known))
            file.parentFile.mkdirs()
            val temp = File.createTempFile("deck-words", ".tmp", file.parentFile)
            try {
                temp.writeText(data.toString())
                try {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                temp.delete()
            }
        }
    }
}
