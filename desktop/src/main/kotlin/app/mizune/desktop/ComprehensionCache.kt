package app.mizune.desktop

import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.DictionaryInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

/** Store counts rather than percentages so a deck refresh needs no dictionary work. */
internal class ComprehensionCache(private val dir: File) {
    fun entry(sources: List<String>, selection: List<String?>, dictionaries: List<DictionaryInfo>): File {
        val key = JSONArray().put(1).put(JSONArray(sources)).put(JSONArray(selection))
            .put(JSONArray(dictionaries.map { it.toString() })).toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(dir, Base64.getUrlEncoder().withoutPadding().encodeToString(digest) + ".json")
    }

    fun read(file: File): Comprehension? = runCatching {
        val data = JSONObject(file.readText())
        Comprehension(data.keySet().associateWith { data.getInt(it).also { n -> require(n > 0) } })
    }.getOrNull()

    fun write(file: File, result: Comprehension) {
        runCatching {
            dir.mkdirs()
            val temp = File.createTempFile("counts", ".tmp", dir)
            try {
                temp.writeText(JSONObject(result.counts).toString())
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
    }
}
