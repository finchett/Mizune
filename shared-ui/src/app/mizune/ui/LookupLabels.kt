package app.mizune.ui

import app.mizune.dictionary.PlainEntry
import app.mizune.dictionary.WordMark

/** Only the first of a list of dictionary tags starts with a capital. */
private fun tagLabel(index: Int, type: String): String {
    val text = tr(type.replaceFirstChar { it.uppercase() })
    return if (index == 0) text else text.replaceFirstChar { it.lowercase() }
}

internal fun WordMark.hint(): String = says.split(", ").mapIndexed(::tagLabel).joinToString(", ")

internal fun frequencyHint(rank: Double): String =
    tr("Frequency rank {0}", rank.toString().removeSuffix(".0"))

/** JMnedict has a generated name type before any glossary text. Keep dictionary text intact. */
internal fun PlainEntry.displayMeaning(): String {
    if (reading == null) return meaning
    val label = meaning.substringBefore(": ")
    val translated = label.split(" or ").mapIndexed(::tagLabel)
    return translated.joinToString(tr(" or ")) + meaning.removePrefix(label)
}
