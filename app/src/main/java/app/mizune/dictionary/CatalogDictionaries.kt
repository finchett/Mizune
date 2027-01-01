package app.mizune.dictionary

import android.content.Context
import app.mizune.ui.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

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

    /** Serialise catalogue and file imports so their progress and dictionary order agree. */
    val imports = Any()
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()

    /** Downloads and imports [entries] one after another in the background, skipping any already under way. */
    @Synchronized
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
                if (DictionaryCatalog.installed(entry, database.dictionaries()) == null) {
                    _status.value = tr("Installing a dictionary…")
                    try {
                        status(Install.Importing(0))
                        val info = YomitanImporter(database).import(zip.name, { status(Install.Importing(it.terms)) }) { zip.inputStream() }
                        DictionaryCatalog.place(database, info)
                    } finally {
                        _status.value = null
                    }
                }
            }
            status(Install.Done)
        } catch (e: Exception) {
            status(Install.Failed(e.message ?: e.toString()))
        } finally {
            zip.delete()
            File(zip.path + ".part").delete()
        }
    }
}
