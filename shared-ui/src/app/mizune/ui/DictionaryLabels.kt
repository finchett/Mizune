package app.mizune.ui

import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryCatalog.Entry

/** Suggestions only. Installed dictionaries and their order determine what lookups and cards use. */
internal fun suggestedDictionary(peek: String?, display: String): Entry =
    DictionaryCatalog.JMDICT.firstOrNull { it.language == peek }
        ?: DictionaryCatalog.JMDICT.firstOrNull { it.language == display }
        ?: DictionaryCatalog.ENGLISH

internal fun Entry.languageName() = when (val code = language) {
    "hu" -> tr("Hungarian")
    "sl" -> tr("Slovenian")
    "sv" -> tr("Swedish")
    null -> name
    else -> languageLabel(code)
}

internal fun Entry.label() = when {
    language != null -> "JMdict · ${languageName()}"
    this == DictionaryCatalog.JPDB -> tr(name)
    else -> name
}

internal fun Entry.detail(fallback: Boolean) = when {
    fallback -> tr("English definitions can fill gaps in the other dictionary.")
    language != null -> tr("Japanese–{0} dictionary.", languageName())
    else -> tr(description)
}

internal fun Entry.downloadSize(): String {
    val size = megabytes.toString()
    return if (InterfaceLanguage.current == "es") size.replace('.', ',') else size
}
