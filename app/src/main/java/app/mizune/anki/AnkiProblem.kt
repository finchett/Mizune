package app.mizune.anki

internal enum class AnkiProblem(val message: String, val action: String) {
    Missing("AnkiDroid isn't installed", "Get AnkiDroid ↗"),
    Permission("Mizune needs permission to use AnkiDroid", "Grant permission"),
    Unreachable("AnkiDroid isn't answering", "Retry"),
}

/** AnkiDroid can serve cards without its window open. Only query it once access is granted. */
internal fun ankiProblem(installed: () -> Boolean, permitted: () -> Boolean, responds: () -> Boolean): AnkiProblem? =
    try {
        when {
            !installed() -> AnkiProblem.Missing
            !permitted() -> AnkiProblem.Permission
            !responds() -> AnkiProblem.Unreachable
            else -> null
        }
    } catch (_: Exception) {
        AnkiProblem.Unreachable
    }
