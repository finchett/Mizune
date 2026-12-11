package app.mizune.dictionary

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * The dictionaries worth having beside the bundled JMdict ([DictionaryCatalog]), downloaded from
 * where their makers publish them: any of them from Settings, and the default ones, the frequency
 * list and the names, by themselves on a new install, as nothing lets them be bundled.
 */
object CatalogDictionaries {
    /** Where a dictionary that was asked for has got to. */
    sealed interface Install {
        data object Queued : Install
        data class Downloading(val fraction: Float) : Install
        data class Importing(val terms: Int) : Install
        data object Done : Install
        data class Failed(val message: String) : Install
    }

    private val _installs = MutableStateFlow<Map<String, Install>>(emptyMap())
    /** Each dictionary asked for since the app started, by its catalog id. */
    val installs: StateFlow<Map<String, Install>> = _installs.asStateFlow()

    /** Whether [install] is still waiting or going in. */
    fun underWay(install: Install?) = install != null && install != Install.Done && install !is Install.Failed

    /** One import at a time, the bundled dictionaries' included. */
    val imports = Any()

    private fun prefs(context: Context) = context.getSharedPreferences("catalog_dictionaries", Context.MODE_PRIVATE)

    /**
     * On a new install, sends for the default dictionaries ([DictionaryCatalog.DEFAULTS]: the
     * frequency list and the names), at each start until each is in. After that it's left alone,
     * so one removed stays removed; an install from before one was a default is never sent it.
     * Call it before the bundled dictionaries are set up, which is how a new install is told.
     */
    fun fetchDefaults(context: Context, database: DictionaryDatabase) {
        val prefs = prefs(context)
        val new = context.getSharedPreferences("bundled_dictionaries", Context.MODE_PRIVATE).all.isEmpty()
        val installed = database.dictionaries()
        val wanted = DictionaryCatalog.DEFAULTS.filter { entry ->
            val key = defaultKey(entry)
            if (!prefs.contains(key) && new) prefs.edit { putString(key, "wanted") }
            val stillWanted = prefs.getString(key, null) == "wanted"
            if (stillWanted && DictionaryCatalog.installed(entry, installed) != null) prefs.edit { putString(key, "done") }
            prefs.getString(key, null) == "wanted"
        }
        if (wanted.isNotEmpty()) install(context, database, wanted)
    }

    /** Downloads and imports [entries] one after another in the background, skipping any already under way. */
    fun install(context: Context, database: DictionaryDatabase, entries: List<DictionaryCatalog.Entry>) {
        val todo = entries.filter { !underWay(_installs.value[it.id]) }
        if (todo.isEmpty()) return
        _installs.update { it + todo.map { entry -> entry.id to Install.Queued } }
        val app = context.applicationContext
        Thread({ todo.forEach { install(app, database, it) } }, "dictionary-install").start()
    }

    private fun install(context: Context, database: DictionaryDatabase, entry: DictionaryCatalog.Entry) {
        fun status(state: Install) = _installs.update { it + (entry.id to state) }
        val zip = File(context.cacheDir, "dictionaries/${entry.id}.zip")
        try {
            // (in already: asked for twice, the second as the first landed)
            if (DictionaryCatalog.installed(entry, database.dictionaries()) != null) return status(Install.Done)
            DictionaryCatalog.download(entry, zip) { status(Install.Downloading(it)) }
            status(Install.Queued)
            synchronized(imports) {
                status(Install.Importing(0))
                val info = YomitanImporter(database).import(zip.name, { status(Install.Importing(it.terms)) }) { zip.inputStream() }
                if (entry == DictionaryCatalog.JITENDEX) {
                    // first in the results, in place of the JMdict it builds on
                    repeat(database.dictionaries().indexOfFirst { it.id == info.id }) { database.move(info.id, -1) }
                    database.dictionaries().filter { it.title.startsWith(DictionaryCatalog.JMDICT_PREFIX) }
                        .forEach { database.setEnabled(it.id, false) }
                }
            }
            if (entry.recommended) prefs(context).edit { putString(defaultKey(entry), "done") }
            status(Install.Done)
        } catch (e: Exception) {
            status(Install.Failed(e.message ?: e.toString()))
        } finally {
            zip.delete()
        }
    }

    /** Whether a default's wanted or done; the frequency list keeps the key it had when it was the only one. */
    private fun defaultKey(entry: DictionaryCatalog.Entry) =
        if (entry == DictionaryCatalog.JPDB) "frequency_list" else "default_dictionary:${entry.id}"
}
