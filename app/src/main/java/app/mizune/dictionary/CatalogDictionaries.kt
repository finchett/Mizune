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
 * where their makers publish them: any of them from Settings, and the frequency list by itself on
 * a new install, as nothing lets it be bundled.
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
     * On a new install, sends for the frequency list, at each start until it's in. After that it's
     * left alone, so one removed stays removed; an install from before this is never sent one.
     * Call it before the bundled dictionaries are set up, which is how a new install is told.
     */
    fun fetchFrequencyList(context: Context, database: DictionaryDatabase) {
        val prefs = prefs(context)
        if (!prefs.contains(FREQUENCY_LIST)) {
            val new = context.getSharedPreferences("bundled_dictionaries", Context.MODE_PRIVATE).all.isEmpty()
            if (!new) return
            prefs.edit { putString(FREQUENCY_LIST, "wanted") }
        }
        if (prefs.getString(FREQUENCY_LIST, null) != "wanted") return
        if (DictionaryCatalog.installed(DictionaryCatalog.JPDB, database.dictionaries()) != null) {
            prefs.edit { putString(FREQUENCY_LIST, "done") }
        } else {
            install(context, database, listOf(DictionaryCatalog.JPDB))
        }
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
            if (entry == DictionaryCatalog.JPDB) prefs(context).edit { putString(FREQUENCY_LIST, "done") }
            status(Install.Done)
        } catch (e: Exception) {
            status(Install.Failed(e.message ?: e.toString()))
        } finally {
            zip.delete()
        }
    }

    private const val FREQUENCY_LIST = "frequency_list"
}
