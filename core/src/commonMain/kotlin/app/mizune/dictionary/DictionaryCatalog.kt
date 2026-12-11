package app.mizune.dictionary

/**
 * Yomitan dictionaries worth having beside the bundled JMdict, downloaded from where their makers
 * publish them. Once installed, each is known by the start of its title. The recommended ones, the
 * frequency list and the names, come by themselves on a new install ([DEFAULTS]); the rest are
 * there to add.
 */
object DictionaryCatalog {
    data class Entry(
        val id: String,
        val name: String,
        val description: String,
        val url: String,
        /** About how big the download is, to say before it starts. */
        val megabytes: Int,
        val titlePrefix: String,
        /** Downloaded by itself on a new install. */
        val recommended: Boolean,
    )

    val JITENDEX = Entry(
        id = "jitendex",
        name = "Jitendex",
        description = "Fuller English definitions, with example sentences. Takes over from the built-in JMdict.",
        url = "https://github.com/stephenmk/stephenmk.github.io/releases/latest/download/jitendex-yomitan.zip",
        megabytes = 39,
        titlePrefix = "Jitendex",
        // (never by itself: the bundled JMdict is the one to start with, and this is for those who'd rather have it)
        recommended = false,
    )
    val JPDB = Entry(
        id = "jpdb",
        name = "JPDB frequency",
        description = "How common each word is, counted across anime, dramas, novels and games.",
        url = "https://github.com/Kuuuube/yomitan-dictionaries/releases/download/yomitan-permalink/JPDB_v2.2_Frequency_Kana.zip",
        megabytes = 6,
        titlePrefix = "JPDB",
        recommended = true,
    )
    val JMNEDICT = Entry(
        id = "jmnedict",
        name = "JMnedict",
        description = "Names of people and places, for the ones a regular dictionary doesn't have.",
        url = "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMnedict.zip",
        megabytes = 11,
        titlePrefix = "JMnedict",
        // (and a lookup that finds only a name is seen for one, so the word picked for a line can pass it over)
        recommended = true,
    )
    val ENTRIES = listOf(JPDB, JMNEDICT, JITENDEX)

    /** What a new install downloads by itself, beside the bundled JMdict. */
    val DEFAULTS = ENTRIES.filter { it.recommended }

    /** The bundled JMdict's title starts so; Jitendex turns it off. */
    const val JMDICT_PREFIX = "JMdict"

    fun installed(entry: Entry, dictionaries: List<DictionaryInfo>): DictionaryInfo? =
        dictionaries.firstOrNull { it.title.startsWith(entry.titlePrefix) }

    /**
     * Whether what [result] found is only a name, as 永束 in JMnedict: every one of its longest
     * entries comes from a names dictionary, and none from another that has it as a word (林 is
     * a name, and a forest).
     */
    fun isOnlyAName(result: LookupResult): Boolean {
        val first = result.entries.firstOrNull() ?: return false
        return result.entries.takeWhile { it.sourceLength == first.sourceLength }.all { entry ->
            entry.definitions.isNotEmpty() && entry.definitions.all { it.dictionaryTitle.startsWith(JMNEDICT.titlePrefix) }
        }
    }

    /**
     * Whether what [result] found can go after a name, as くん, さん, 先輩 or たち do: one of its
     * longest entries is a suffix. (Right after a name, くん is 君, though the dictionary has 訓 first.)
     */
    fun followsAName(result: LookupResult): Boolean {
        val first = result.entries.firstOrNull() ?: return false
        return result.entries.takeWhile { it.sourceLength == first.sourceLength }.any { entry ->
            entry.definitions.any { definition -> definition.definitionTags.split(' ').any { it == "suf" || it == "n-suf" } }
        }
    }
}
