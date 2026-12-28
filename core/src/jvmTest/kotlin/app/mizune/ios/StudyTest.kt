package app.mizune.ios

import app.mizune.dictionary.*
import java.io.File
import kotlin.test.*
import org.json.JSONObject

class StudyTest {
    @Test fun importAndLookupWithUtf16Offsets() {
        val study = Study(DictionaryDatabase { JdbcSql("jdbc:sqlite::memory:") })
        File("../app/src/main/assets/dictionaries/JMdict_english.zip").inputStream().use {
            study.install("JMdict.zip", it)
        }
        val line = "🍚食べた"
        val result = JSONObject(study.lookup(line, 2, 0, "I ate.", "Episode", 1.0, 2.0))
        assertTrue("食べる" in study.studyWords(line))
        assertEquals("食べる", result.getString("word"))
        assertEquals("🍚<b>食べた</b>", result.getJSONObject("fields").getString("Sentence"))
        assertTrue(result.getJSONArray("words").length() > 0)
        val entry = result.getJSONArray("entries").getJSONObject(0)
        assertEquals("食べる", entry.getString("word"))
        assertEquals("🍚<b>食べた</b>", entry.getJSONObject("fields").getString("Sentence"))
        assertTrue(entry.getJSONArray("definitions").length() > 0)
    }

    @Test fun embeddedAndSidecar() {
        val tracks = Tracks()
        val sidecar = tracks.parse("1\n00:00:01,000 --> 00:00:03,000\nこんにちは\n".encodeToByteArray(), "Episode.ja.srt", "en")
        assertEquals("ja", JSONObject(sidecar).getString("language"))
        val packets = """[{"start":1.0,"end":3.0,"text":"0,0,Default,,0,0,0,,こんにちは"}]"""
        val embedded = tracks.embedded("Dialogue", "jpn", packets, true)
        assertEquals("こんにちは", JSONObject(embedded).getJSONArray("cues").getJSONObject(0).getString("text"))
    }
}
