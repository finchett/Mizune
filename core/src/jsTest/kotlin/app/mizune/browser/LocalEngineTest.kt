package app.mizune.browser

import org.khronos.webgl.Uint8Array
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@JsModule("@sqlite.org/sqlite-wasm")
private external fun sqlite3InitModule(): Promise<dynamic>

@JsModule("fflate")
private external object EngineZip {
    fun zipSync(files: dynamic): Uint8Array
    fun strToU8(text: String): Uint8Array
}

/** The extension's own engine over the real SQLite WebAssembly, in memory. */
class LocalEngineTest {
    private fun dictionary(terms: Boolean = true): Uint8Array {
        val files: dynamic = js("({})")
        files["index.json"] = EngineZip.strToU8("""{"title":"JMdict","revision":"1","format":3}""")
        if (terms) files["term_bank_1.json"] = EngineZip.strToU8("""[["食べる","たべる","v1","v1",0,["to eat"],1,""],["猫","ねこ","n","",0,["cat"],2,"⭐"]]""")
        files["term_meta_bank_1.json"] = EngineZip.strToU8("""[["食べる","freq",120],["猫","freq",{"value":9,"displayValue":"9★"}]]""")
        return EngineZip.zipSync(files)
    }

    @Test
    fun importsLooksUpAndManagesDictionaries(): Promise<Unit> = sqlite3InitModule().then<Unit> { sqlite3: dynamic ->
        val db = js("new sqlite3.oo1.DB(':memory:')")
        val engine = LocalEngine(db)
        val catalogue = JSON.parse<dynamic>(engine.handle("""{"type":"catalog"}""")).entries
        val spanish = (0 until catalogue.length as Int).single { catalogue[it].language == "es" }
        assertEquals("JMdict · Spanish", catalogue[spanish].name)
        assertEquals(1.3, catalogue[spanish].megabytes)
        assertEquals(false, catalogue[spanish].recommended)
        val progress = mutableListOf<String>()
        val imported = JSON.parse<dynamic>(engine.importDictionary("test.zip", dictionary()) { progress += it })
        assertEquals("dictionaries", imported.type)
        assertEquals("JMdict", imported.imported.title)
        assertTrue(progress.isNotEmpty())

        val hello = JSON.parse<dynamic>(engine.handle("""{"type":"hello","id":"7","settings":{"anki":false,"lineSize":40}}"""))
        assertEquals("7", hello.id)
        assertEquals(1, hello.dictionaries)
        assertEquals(40, hello.lineSize)
        assertEquals(true, hello.local)

        val lookup = JSON.parse<dynamic>(engine.handle("""{"type":"lookup","text":"食べさせられなかった","start":0}"""))
        assertEquals(10, lookup.matchLength)
        assertEquals("食べる", lookup.entries[0].expression)
        assertEquals("120", lookup.entries[0].frequencies[0].display)

        val cat = JSON.parse<dynamic>(engine.handle("""{"type":"lookup","text":"猫だ","start":0}"""))
        assertEquals("9★", cat.entries[0].frequencies[0].display)

        // simple lookup: the word's meaning in its line, and its marks
        val simple = JSON.parse<dynamic>(engine.handle("""{"type":"lookup","text":"猫だ","start":0,"simple":true,"translation":"It's a cat."}"""))
        assertEquals(0, simple.plain.entry)
        assertEquals(9, simple.plain.rank)
        assertEquals("cat", simple.plain.meaning)
        assertEquals(true, simple.plain.inContext)
        assertEquals("common", simple.plain.marks[0].kind)
        assertEquals(js("undefined"), cat.plain)
        // the line's words, for the word under the pointer
        val words = JSON.parse<dynamic>(engine.handle("""{"type":"lineWords","text":"ほら猫だ"}"""))
        assertEquals(2, words.words[0][0])
        assertEquals(3, words.words[0][1])
        val settings = """{"anki":true,"vocabulary":{"highlight":true,"decks":["Study"]}}"""
        engine.handle("""{"type":"hello","settings":$settings}""")
        fun pick() = JSON.parse<dynamic>(engine.handle("""{"type":"lookupLine","text":"猫が食べた","simple":true}"""))
        assertEquals(0, pick().start)
        engine.setWords(settings, arrayOf("猫", "食べる"), arrayOf("猫"))
        val young = pick()
        assertEquals(2, young.start)
        assertEquals("食べる", young.plain.deckWord)
        val styles = JSON.parse<dynamic>(engine.handle("""{"type":"lineWords","text":"猫が食べた"}""")).styles
        assertEquals(true, styles[0][3])
        assertEquals(false, styles[1][3])
        // A late answer for the old deck must not dim words in the new deck.
        engine.handle("""{"type":"hello","settings":${settings.replace("Study", "Other")}}""")
        engine.setWords(settings, arrayOf("猫"), arrayOf("猫"))
        assertEquals(0, pick().start)
        assertEquals(null, pick().plain.deckWord)
        val simpleOn = JSON.parse<dynamic>(engine.handle("""{"type":"hello","settings":{"simpleLookup":true}}"""))
        assertEquals(true, simpleOn.simpleLookup)

        // the panel's word for a line: the first kanji that has an entry, past the kana before it
        val line = JSON.parse<dynamic>(engine.handle("""{"type":"lookupLine","text":"ほら、猫だ"}"""))
        assertEquals(3, line.start)
        assertEquals("猫", line.entries[0].expression)
        val none = JSON.parse<dynamic>(engine.handle("""{"type":"lookupLine","text":"♪～"}"""))
        assertEquals(0, none.entries.length)

        val list = JSON.parse<dynamic>(engine.handle("""{"type":"dictionaries"}"""))
        val id = list.dictionaries[0].id
        engine.handle("""{"type":"enableDictionary","id":$id,"enabled":false}""")
        assertEquals(0, JSON.parse<dynamic>(engine.handle("""{"type":"hello"}""")).dictionaries)
        assertEquals(0, JSON.parse<dynamic>(engine.handle("""{"type":"deleteDictionary","id":$id}""")).dictionaries.length)

        // A user can download frequencies before any definitions. The player still needs a dictionary.
        val frequencies = JSON.parse<dynamic>(engine.importDictionary("ranks.zip", dictionary(terms = false)) {})
        assertEquals("JMdict", frequencies.imported.title)
        assertEquals(0, JSON.parse<dynamic>(engine.handle("""{"type":"hello"}""")).dictionaries)

        val refused = JSON.parse<dynamic>(engine.handle("""{"type":"addCard","settings":{"anki":false}}"""))
        assertEquals("error", refused.type)
        Unit
    }

    @Test
    fun localPreviewUsesTheInterfaceHintWithAnkiOffline(): Promise<Unit> = sqlite3InitModule().then<Unit> { sqlite3: dynamic ->
        val engine = LocalEngine(js("new sqlite3.oo1.DB(':memory:')"))
        val global = js("globalThis")
        val original = global.XMLHttpRequest
        try {
            global.XMLHttpRequest = js("(function () { this.open = this.setRequestHeader = this.send = function () {}; this.status = 503; })")
            val response = engine.handle("""{"type":"anki","settings":{"ankiUrl":"http://127.0.0.1:8766"},"translationHint":"Mostrar traducción","translation":"Nice weather."}""")
            val look = JSON.parse<dynamic>(response).look
            assertTrue("content: \"Mostrar traducción\"" in (look.css as String))
            assertEquals("Nice weather.", look.fields.Translation)
        } finally {
            global.XMLHttpRequest = original
        }
        Unit
    }

    @Test
    fun subtitlesAreReadAsTheAppReadsThem(): Promise<Unit> = sqlite3InitModule().then<Unit> { sqlite3: dynamic ->
        val engine = LocalEngine(js("new sqlite3.oo1.DB(':memory:')"))
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml"><body><p begin="1s" end="2s">はい</p></body></tt>"""
        val data = kotlin.io.encoding.Base64.encode(ttml.encodeToByteArray())
        val reply = JSON.parse<dynamic>(engine.handle("""{"type":"subtitles","name":"x.ja.ttml","data":"$data"}"""))
        assertEquals("はい", reply.cues[0].text)
        assertEquals(1, reply.cues[0].start)

        val empty = JSON.parse<dynamic>(engine.handle("""{"type":"subtitles","name":"empty.srt","data":""}"""))
        assertEquals("error", empty.type)
        assertEquals("noSubtitleLines", empty.problem)
        assertEquals("There are no lines in empty.srt that Mizune can read", empty.message)
        Unit
    }
}
