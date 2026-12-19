package app.mizune.desktop

import app.mizune.anki.AnkiBackend
import app.mizune.anki.CardFormats
import app.mizune.anki.CardMedia
import app.mizune.anki.MinedWord
import app.mizune.anki.MizuneNoteType
import app.mizune.anki.Picture
import app.mizune.dictionary.DictionaryDatabase
import app.mizune.dictionary.JdbcSql
import app.mizune.dictionary.YomitanImporter
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class BrowserHostTest {
    @Test fun firefoxIsInReviewOnlyWhileFirefoxAddOnsSaysSo() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var status = 401
        server.createContext("/addon/") { exchange ->
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        server.start()
        try {
            val api = "http://127.0.0.1:${server.address.port}/addon/"
            assertTrue(BrowserHost.firefoxInReview(api))
            status = 200
            assertFalse(BrowserHost.firefoxInReview(api))
        } finally {
            server.stop(0)
        }
        // nobody to ask: as if it were listed, since the link works either way
        assertFalse(BrowserHost.firefoxInReview("http://127.0.0.1:1/addon/"))
    }

    private val dir: File = Files.createTempDirectory("browser-host").toFile()
    private val node = "app/mizune-test-browser-host"

    @After fun cleanUp() {
        Preferences.userRoot().node(node).removeNode()
        dir.deleteRecursively()
    }

    private class FakeAnki : AnkiBackend {
        val notes = mutableMapOf<Long, Map<String, String>>()
        val media = mutableListOf<String>()
        /** Anki closed: nothing answers. */
        var closed = false
        val types = mutableListOf("Japanese sentences+")
        val deckNames = mutableListOf("Mining")
        override fun noteTypes() = if (closed) throw app.mizune.anki.AnkiUnreachable() else types.toList()
        override fun fieldNames(noteType: String) =
            if (noteType == MizuneNoteType.NAME) MizuneNoteType.fields else CardFormats.JapaneseSentencesPlus.fields.keys.toList()
        override fun decks() = if (closed) throw app.mizune.anki.AnkiUnreachable() else deckNames.toList()
        override fun createNoteType(name: String, fields: List<String>, css: String, templates: List<app.mizune.anki.CardTemplate>) { types += name }
        override fun createDeck(name: String) { deckNames += name }
        override fun findNotes(deck: String, field: String, value: String) = notes.filterValues { it[field] == value }.keys.toList()
        override fun updateFields(noteId: Long, fields: Map<String, String>) { notes[noteId] = notes.getValue(noteId) + fields }
        override fun storeMedia(name: String, data: ByteArray): String = name.also { media += it }
        override fun addNote(deck: String, noteType: String, fields: Map<String, String>, tags: List<String>, allowDuplicate: Boolean): Long =
            (notes.size + 1L).also { notes[it] = fields }
        override fun deleteNotes(ids: List<Long>) { ids.forEach(notes::remove) }
    }

    private class Media : CardMedia {
        var audio: ByteArray? = null
        var image: ByteArray? = null
        override fun audio(word: MinedWord): ByteArray = "ogg".encodeToByteArray()
        override fun image(word: MinedWord): Picture? = image?.let { Picture("webp", it) }
    }

    private val anki = FakeAnki()
    private val media = Media()

    private fun host(ankiOn: Boolean = true): BrowserHost {
        val settings = Settings(node)
        if (ankiOn) {
            settings.updateAnkiEnabled(true)
            settings.updateAnkiDeck("Mining")
            settings.updateAnkiNoteType("Japanese sentences+")
            settings.fillCardFormat("Japanese sentences+", CardFormats.JapaneseSentencesPlus.fields.keys.toList())
        } else {
            settings.updateAnkiEnabled(false)
        }
        // a made-up dictionary of two words
        val database = DictionaryDatabase { JdbcSql("jdbc:sqlite:" + File(dir, "dictionaries.db").path) }
        YomitanImporter(database).import("test.zip", {}) { ByteArrayInputStream(dictionary()) }
        return BrowserHost(
            dataDir = dir,
            cacheDir = File(dir, "cache"),
            settings = { Settings(node) },
            anki = { anki },
            media = { _, attachments -> media.also { it.audio = attachments.audio; it.image = attachments.image } },
            openAnki = { opened++; app.mizune.browser.ExtensionEngine.AnkiStart.Opening },
        )
    }

    private var opened = 0

    private fun dictionary(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            listOf(
                "index.json" to """{"title":"Test","revision":"1","format":3}""",
                "term_bank_1.json" to """[["食べる","たべる","v1","v1",0,["to eat"],1,""],["駅","えき","n","",0,["station"],2,""]]""",
            ).forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Sends [messages] through [BrowserHost.serve] as a browser would, and reads back every reply. */
    private fun exchange(host: BrowserHost, vararg messages: JSONObject): List<JSONObject> {
        val input = ByteArrayOutputStream().also { out -> messages.forEach { BrowserHost.write(out, it) } }
        val output = ByteArrayOutputStream()
        host.serve(ByteArrayInputStream(input.toByteArray()), output)
        // cards are answered from their own thread; give it a moment to finish
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            val replies = readAll(output.toByteArray())
            if (replies.size == messages.size) return replies
            Thread.sleep(20)
        }
        return readAll(output.toByteArray())
    }

    private fun readAll(bytes: ByteArray): List<JSONObject> {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        return buildList { while (input.available() > 0) add(BrowserHost.read(input)) }
    }

    @Test fun saysHowItsCardLooks() {
        // off: nothing more to say
        assertEquals(false, host(ankiOn = false).handle(JSONObject().put("type", "cardLook")).getBoolean("enabled"))
        // on, with a note type only Anki knows the look of, and this Anki can't say: where it goes, no look
        var look = host().handle(JSONObject().put("type", "cardLook"))
        assertEquals("cardLook", look.getString("type"))
        assertTrue(look.getBoolean("enabled"))
        assertEquals("Mining", look.getString("deck"))
        assertEquals("Japanese sentences+", look.getString("noteType"))
        assertTrue(look.isNull("look"))
        // Mizune's own note type is known without Anki: its templates and CSS, over a sample card's fields
        look = host().also { Settings(node).updateAnkiNoteType(MizuneNoteType.NAME) }.handle(JSONObject().put("type", "cardLook").put("translation", "It's nice out today"))
        assertEquals(MizuneNoteType.NAME, look.getString("noteType"))
        val drawn = look.getJSONObject("look")
        assertEquals(MizuneNoteType.css, drawn.getString("css"))
        assertEquals(MizuneNoteType.templates.size, drawn.getJSONArray("templates").length())
        assertTrue(drawn.getJSONObject("fields").toString().contains("天気"))
    }

    @Test fun recognisesHowBrowsersStartIt() {
        assertTrue(BrowserHost.isLaunchedByBrowser(arrayOf("chrome-extension://${BrowserHost.CHROMIUM_ID}/")))
        assertTrue(BrowserHost.isLaunchedByBrowser(arrayOf("chrome-extension://${BrowserHost.CHROMIUM_ID}/", "--parent-window=0")))
        assertTrue(BrowserHost.isLaunchedByBrowser(arrayOf("/home/a/.mozilla/native-messaging-hosts/app.mizune.host.json", BrowserHost.GECKO_ID)))
        assertFalse(BrowserHost.isLaunchedByBrowser(arrayOf("/videos/Some Show 01.mkv")))
        assertFalse(BrowserHost.isLaunchedByBrowser(emptyArray()))
    }

    @Test fun helloThenLookupAnsweredInOrderWithTheirIds() {
        val replies = exchange(
            host(),
            JSONObject().put("type", "hello").put("id", "1"),
            JSONObject().put("type", "lookup").put("id", "2").put("text", "駅まで食べさせられなかった").put("start", 3),
            JSONObject().put("type", "nonsense").put("id", "3"),
        )
        assertEquals(listOf("1", "2", "3"), replies.map { it.getString("id") })
        val hello = replies[0]
        assertEquals(app.mizune.browser.ExtensionEngine.PROTOCOL, hello.getInt("protocol"))
        assertEquals(1, hello.getInt("dictionaries"))
        assertTrue(hello.getBoolean("anki"))
        assertEquals(listOf("A"), hello.getJSONObject("keys").getJSONArray("AddCard").map { it })
        assertTrue(hello.getJSONObject("theme").getJSONObject("dark").getString("primary").matches(Regex("#[0-9A-F]{6}")))

        val entry = replies[1].getJSONArray("entries").getJSONObject(0)
        assertEquals("食べる", entry.getString("expression"))
        assertEquals("食べさせられなかった".length, replies[1].getInt("matchLength"))
        assertTrue(entry.getJSONArray("definitions").getJSONObject(0).getString("glossary").contains("to eat"))
        assertEquals("error", replies[2].getString("type"))
    }

    @Test fun browserVocabularyFollowsTheDeckAndKeepsItsLastSnapshotWhileOffline() {
        host()
        var online = true
        val anki = app.mizune.anki.AnkiConnect("http://127.0.0.1:8766") { _, body ->
            if (!online) throw app.mizune.anki.AnkiUnreachable()
            val request = JSONObject(body)
            val result = when (request.getString("action")) {
                "version" -> "6"
                "findNotes" -> if ("prop:ivl>=21" in body) "[1]" else "[1,2]"
                "notesInfo" -> """[{"noteId":1,"modelName":"Basic","fields":{"Word":{"value":"駅"}},"cards":[3]},
                    {"noteId":2,"modelName":"Basic","fields":{"Word":{"value":"食べる"}},"cards":[4]}]"""
                "getDecks" -> """{"Study::Sub":[4],"Other":[3]}"""
                else -> error(body)
            }
            """{"error":null,"result":$result}"""
        }
        val host = BrowserHost(dir, settings = { Settings(node) }, anki = { anki })
        val settings = Settings(node)
        settings.updateAnkiUrl("http://127.0.0.1:8766")
        val change = JSONObject("""{"type":"updateSettings","settings":{"vocabulary":{
            "frequency":true,"thresholds":[1000,15000,50000],"colours":[null,null,123,null],
            "highlight":true,"decks":["Study"],"matureOnly":true}}}""")
        val hello = host.handle(change)
        assertEquals(123, hello.getJSONObject("vocabulary").getJSONArray("colours").getInt(2))
        assertEquals("Mining", hello.getString("cardDeck"))
        settings.reloadShared()
        assertEquals(setOf("Study"), settings.decksToCheck)
        assertEquals("Mining", settings.ankiDeck)
        assertEquals(listOf(1000, 15000, 50000), settings.frequencyPalette.thresholds)
        fun ask(type: String) = host.handle(JSONObject().put("type", type).put("text", "駅で食べた")
            .put("simple", true).put("word", "食べる"))
        assertEquals("ready", ask("ankiStatus").getString("state"))
        assertEquals("refreshDeck", ask("refreshDeck").getString("type"))
        val score = host.handle(JSONObject("""{"type":"comprehension","lines":["駅で食べた"]}"""))
        assertEquals(50, score.getInt("percentage"))
        assertEquals(1, score.getInt("matched"))
        assertEquals(2, score.getInt("total"))
        assertEquals(2, ask("lookupLine").getInt("start"))
        assertEquals("食べる", ask("lookupLine").getJSONObject("plain").getString("deckWord"))
        assertEquals("Study::Sub", ask("deckNames").getJSONArray("decks").getString(0))
        online = false
        assertEquals("unreachable", ask("ankiStatus").getString("state"))
        assertEquals("error", ask("refreshDeck").getString("type"))
        assertTrue(ask("lineWords").getJSONArray("styles").getJSONArray(0).getBoolean(3))
        settings.updateAnkiEnabled(false)
        ask("hello")
        assertFalse(ask("lineWords").getJSONArray("styles").getJSONArray(0).getBoolean(3))
    }

    @Test fun changesTheSettingsItSharesAndAnswersWithTheirHello() {
        val host = host(ankiOn = false)
        val change = JSONObject()
            .put("id", "7")
            .put("type", "updateSettings")
            .put("settings", JSONObject()
                .put("themeMode", "dark")
                .put("lineSize", 36)
                .put("peekLanguage", "")
                .put("copyLines", true)
                .put("keys", JSONObject().put("Peek", org.json.JSONArray(listOf("P"))).put("FillFit", org.json.JSONArray(listOf("Shift+Z", "Escape")))))
        val reply = exchange(host, change).single()
        assertEquals("7", reply.getString("id"))
        assertEquals("hello", reply.getString("type"))
        assertEquals("dark", reply.getJSONObject("theme").getString("mode"))
        assertEquals(36.0, reply.getDouble("lineSize"), 0.0)
        assertTrue(reply.isNull("peekLanguage"))
        assertTrue(reply.getBoolean("copyLines"))
        // Esc stays fixed, and P moved from wherever it was
        assertEquals(listOf("P"), reply.getJSONObject("keys").getJSONArray("Peek").map { it.toString() })
        assertEquals(listOf("Shift+Z"), reply.getJSONObject("keys").getJSONArray("FillFit").map { it.toString() })

        // the app's own settings, as the app reads them again
        val saved = Settings(node)
        saved.reloadShared()
        assertEquals(app.mizune.ui.ThemeMode.Dark, saved.themeMode)
        assertEquals(36f, saved.subtitleSize)
        assertEquals(null, saved.peekLanguage)
        assertTrue(saved.copyLines)
        assertEquals(listOf("P"), saved.keyMap.keysFor(PlayerAction.Peek).map { it.name })
        // keys the extension doesn't have are left as they were
        assertEquals(listOf("Space"), saved.keyMap.keysFor(PlayerAction.PlayPause).map { it.name })
    }

    @Test fun parsesSubtitleFilesTheAppWould() {
        val srt = "1\n00:00:01,000 --> 00:00:02,500\n駅まで\n\n2\n00:00:03,000 --> 00:00:04,000\n歩こう\n"
        val reply = host().handle(
            JSONObject().put("type", "subtitles").put("name", "Episode 1.ja.srt")
                .put("data", Base64.getEncoder().encodeToString(srt.toByteArray())),
        )
        val cues = reply.getJSONArray("cues")
        assertEquals(2, cues.length())
        assertEquals("駅まで", cues.getJSONObject(0).getString("text"))
        assertEquals(2.5, cues.getJSONObject(0).getDouble("end"), 0.001)
    }

    @Test fun addsACardWithTheRecordingThenCallsTheSecondADuplicate() {
        val host = host()
        val recording = byteArrayOf(1, 2, 3)
        fun card() = JSONObject().put("type", "addCard")
            .put("line", JSONObject().put("text", "駅まで食べさせられなかった").put("start", 12.0).put("end", 14.5))
            .put("start", 3).put("expression", "食べる").put("reading", "たべる")
            .put("title", "Made-up Show: Episode 1")
            .put("audio", Base64.getEncoder().encodeToString(recording)).put("audioType", "audio/webm")

        // checked first, so the page only records for a card that'll go in
        val check = host.handle(card().put("type", "checkCard"))
        assertEquals(check.toString(), "canAdd", check.getString("type"))
        assertTrue(check.getBoolean("audio"))
        assertTrue(check.getBoolean("image"))
        assertTrue(anki.notes.isEmpty())

        val added = host.handle(card())
        assertEquals(added.toString(), "added", added.getString("type"))
        assertTrue(recording.contentEquals(media.audio))
        val note = anki.notes.values.single()
        assertEquals("食べる", note["VocabKanji"])
        assertTrue(note["SentKanji"]!!.contains("<b>食べさせられなかった</b>"))
        assertTrue(anki.media.any { it.endsWith(".ogg") })

        assertEquals("duplicate", host.handle(card().put("type", "checkCard")).getString("type"))
        assertEquals("duplicate", host.handle(card()).getString("type"))
        assertEquals("canAdd", host.handle(card().put("type", "checkCard").put("anyway", true)).getString("type"))
        assertEquals("added", host.handle(card().put("anyway", true)).getString("type"))
    }

    @Test fun saysWhatToSetUpWhenAnkiIsOff() {
        val reply = host(ankiOn = false).handle(
            JSONObject().put("type", "addCard").put("line", JSONObject().put("text", "駅").put("start", 0.0).put("end", 1.0))
                .put("start", 0).put("expression", "駅"),
        )
        assertEquals("error", reply.getString("type"))
        assertTrue(reply.getString("message"), reply.getString("message").contains("Turn on Anki"))
    }

    /** The real conversion, with libmpv: needs ffmpeg to make a WebM like a browser's recording. */
    @Test fun browserMediaBecomesTheAppsOggAndAvif() {
        val ffmpeg = listOf("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/usr/bin/ffmpeg").firstOrNull { File(it).canExecute() }
        assumeTrue(ffmpeg != null && System.getenv("MIZUNE_TEST_MPV") == null)
        val webm = File(dir, "line.webm")
        val made = ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=2", "-c:a", "libopus", webm.path)
            .redirectErrorStream(true).start().waitFor()
        assumeTrue(made == 0 && webm.length() > 0)
        val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

        val media = BrowserMedia(Settings(node), app.mizune.browser.ExtensionEngine.Attachments(webm.readBytes(), "audio/webm;codecs=opus", png, "image/png"), File(dir, "work"))
        val ogg = File(dir, "card.ogg")
        assertTrue(media.audio(dummyWord, ogg))
        assertTrue(ogg.readBytes().take(64).toByteArray().toString(Charsets.ISO_8859_1).let { it.startsWith("OggS") && "OpusHead" in it })
        val avif = media.image(dummyWord, File(dir, "card"))
        assertTrue(avif != null && avif.readBytes().take(32).toByteArray().toString(Charsets.ISO_8859_1).contains("ftypavif"))
    }

    @Test fun aMovingPictureGoesInAsItCame() {
        // the head of an animated WebP: RIFF, size, WEBP, VP8X with the animation flag
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8X".encodeToByteArray() + byteArrayOf(10, 0, 0, 0, 0x02, 0, 0, 0)
        val media = BrowserMedia(Settings(node), app.mizune.browser.ExtensionEngine.Attachments(null, null, webp, "image/webp"), File(dir, "work"))
        val out = media.image(dummyWord, File(dir, "card"))
        assertEquals("webp", out?.extension)
        assertTrue(out!!.readBytes().contentEquals(webp))
        assertTrue(!isAnimatedWebp(webp.copyOf().also { it[20] = 0 }))
    }

    private val dummyWord = MinedWord(
        "駅", 0, 1,
        app.mizune.dictionary.TermEntry("駅", "えき", 1, emptyList(), emptyList(), emptyList(), emptyList()),
        null, "Made-up Show", 0.0, 1.0,
    )

    private fun cardMessage(type: String) = JSONObject().put("type", type)
        .put("line", JSONObject().put("text", "駅まで食べさせられなかった").put("start", 12.0).put("end", 14.5))
        .put("start", 3).put("expression", "食べる").put("reading", "たべる")
        .put("title", "Made-up Show: Episode 1")

    @Test fun addsTheAudioOnceTheCardIsIn() {
        val host = host()
        val added = host.handle(cardMessage("addCard"))
        assertEquals("added", added.getString("type"))
        val noteId = added.getLong("noteId")
        // as a card added before the toolbar button let the page record
        anki.notes[noteId] = anki.notes.getValue(noteId) + ("SentAudio" to "")

        val reply = host.handle(cardMessage("addAudio").put("noteId", noteId)
            .put("audio", Base64.getEncoder().encodeToString(byteArrayOf(4, 5))).put("audioType", "audio/webm"))
        assertEquals("audioAdded", reply.getString("type"))
        assertTrue(reply.getBoolean("added"))
        assertTrue(anki.notes.getValue(noteId).getValue("SentAudio").startsWith("[sound:"))
        assertEquals("Added 食べる’s line", reply.getString("message"))

        val moving = host.handle(cardMessage("addAudio").put("noteId", noteId)
            .put("audio", Base64.getEncoder().encodeToString(byteArrayOf(4, 5))).put("audioType", "audio/webm")
            .put("image", Base64.getEncoder().encodeToString(byteArrayOf(6, 7))).put("imageType", "image/webp"))
        assertEquals("Added 食べる’s line and a moving picture", moving.getString("message"))
        assertTrue(anki.notes.getValue(noteId).values.any { "_moving.webp" in it })
    }

    @Test fun saysWhatsWrongSoThePageCanHelp() {
        val off = host(ankiOn = false)
        assertEquals("cardsOff", off.handle(cardMessage("checkCard")).getString("problem"))

        val host = host()
        anki.closed = true
        val closed = host.handle(cardMessage("checkCard"))
        assertEquals("error", closed.getString("type"))
        assertEquals("ankiClosed", closed.getString("problem"))
        assertEquals("opening", host.handle(JSONObject().put("type", "openAnki")).getString("state"))
        assertEquals(1, opened)
        anki.closed = false
        assertEquals("canAdd", host.handle(cardMessage("checkCard")).getString("type"))
    }

    @Test fun nothingChosenGoesInMizunesOwnOnceAnkiIsOpen() {
        val host = host(ankiOn = false)
        Settings(node).apply { updateAnkiEnabled(true) }
        anki.closed = true
        assertEquals("ankiClosed", host.handle(cardMessage("checkCard")).getString("problem"))
        anki.closed = false
        assertEquals("canAdd", host.handle(cardMessage("checkCard")).getString("type"))
        assertTrue(MizuneNoteType.NAME in anki.types)
        assertTrue(MizuneNoteType.DECK in anki.deckNames)
    }

    @Test fun turnsCardsOnFromTheDialog() {
        val host = host(ankiOn = false)
        assertTrue(host.handle(JSONObject().put("type", "enableCards")).getBoolean("enabled"))
        assertTrue(Settings(node).ankiEnabled)
    }
}
