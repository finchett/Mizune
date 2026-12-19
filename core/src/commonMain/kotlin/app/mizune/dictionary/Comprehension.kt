package app.mizune.dictionary

import kotlin.math.roundToInt

/** Counts study words by dictionary form so the same track can be scored against a new deck. */
class Comprehension(val counts: Map<String, Int>) {
    private val total = counts.values.sum()

    fun percentage(known: Set<String>): Int? {
        if (total == 0) return null
        val matches = counts.entries.sumOf { (word, count) -> if (word in known) count else 0 }
        return (100.0 * matches / total).roundToInt()
    }

    companion object {
        fun index(lines: List<String>, split: (String) -> LineWords): Comprehension {
            val counts = mutableMapOf<String, Int>()
            // Split repeated cues once, but count every occurrence.
            for ((line, copies) in lines.groupingBy { it }.eachCount()) {
                for (word in split(line).words) {
                    if (word.study) counts[word.expression] = (counts[word.expression] ?: 0) + copies
                }
            }
            return Comprehension(counts)
        }
    }
}
