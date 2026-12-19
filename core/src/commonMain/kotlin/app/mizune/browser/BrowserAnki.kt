package app.mizune.browser

import app.mizune.anki.AnkiConnect
import app.mizune.jsonOf
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile

/** Only the background Anki queue touches note ids. Lookups read one immutable snapshot. */
internal class BrowserAnki {
    class Words(val source: Any, val all: Set<String>, val known: Set<String>?, val highlight: Boolean) {
        val highlighted get() = known.takeIf { highlight }
    }

    private object Unconfigured
    @Volatile private var source: Any? = Unconfigured
    @Volatile var snapshot: Words? = null
    // A browser can restart the worker between messages without a fresh hello.
    val words get() = snapshot?.takeIf { source === Unconfigured || it.source == source }

    // A reply for previous settings may arrive after the user has switched decks.
    fun configure(setup: ExtensionEngine.Setup) {
        source = if (setup.ankiEnabled) setup.deckKey else null
    }

    private var notes = emptyMap<Long, String>()
    private var key: Any? = null
    private var loaded = false

    fun handle(type: String, word: String, setup: ExtensionEngine.Setup): JsonObject {
        if (!setup.ankiEnabled) {
            clear()
            return jsonOf("type" to type, "disabled" to true)
        }
        val anki = setup.anki() as AnkiConnect
        return when (type) {
            "ankiStatus" -> {
                val ok = runCatching { anki.version() > 0 }.getOrDefault(false)
                val closed = !ok && runCatching { setup.ankiClosed() }.getOrDefault(false)
                jsonOf("type" to type, "needsDeck" to !loaded, "state" to when {
                    ok -> "ready"
                    closed -> "closed"
                    else -> "unreachable"
                })
            }
            "ankiDecks" -> jsonOf("type" to type, "decks" to anki.decks())
            "deckNames" -> {
                val ids = notes.filterValues { it == word }.keys.toList()
                jsonOf("type" to type, "decks" to anki.decksForNotes(ids, setup.decks))
            }
            "refreshDeck" -> {
                val requested = setup.deckKey
                if (key != requested) {
                    clear()
                    key = requested
                }
                val decks = setup.decks
                val all = anki.deckWords(decks, notes, wordField = setup::wordField)
                // Keep the known-word snapshot even when visual Anki highlighting is off. The
                // comprehension score is opt-in and uses the same deck and maturity rules.
                val known = if (setup.matureOnly) anki.deckWords(decks, all, true, setup::wordField) else all
                notes = all
                loaded = true
                snapshot = if (decks.isEmpty() || (all.isNotEmpty() && all.values.all { it.isBlank() })) null
                    else Words(requested, all.values.toSet(), known.values.toSet(), setup.highlight)
                jsonOf("type" to type)
            }
            else -> error("Unknown Anki request")
        }
    }

    private fun clear() {
        loaded = false
        notes = emptyMap()
        snapshot = null
    }
}
