package app.mizune.ui

import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryCatalog.Entry

/** Suggestions only. Installed dictionaries and their order determine what lookups and cards use. */
internal fun suggestedDictionary(peek: String?, display: String): Entry =
    DictionaryCatalog.JMDICT.firstOrNull { it.language == peek }
        ?: DictionaryCatalog.JMDICT.firstOrNull { it.language == display }
        ?: DictionaryCatalog.ENGLISH

internal fun Entry.languageName() = language?.let(::languageLabel) ?: name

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
    return java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag(InterfaceLanguage.tag(InterfaceLanguage.current)))
        .apply { isGroupingUsed = false }
        .format(megabytes)
}
