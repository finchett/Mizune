package app.mizune.dictionary

/**
 * Yomitan dictionaries downloaded from their publishers. Match by the title inside the zip,
 * omitting its date, so a new release doesn't make an installed dictionary look missing.
 */
object DictionaryCatalog {
    data class Entry(
        val id: String,
        val name: String,
        val description: String,
        val url: String,
        /** About how big the download is, to say before it starts. */
        val megabytes: Number,
        val titlePrefix: String,
        /** Offered alongside the chosen JMdict edition during setup. */
        val recommended: Boolean,
        /** Language of the definitions in this edition of JMdict. */
        val language: String? = null,
    )

    val JITENDEX = Entry(
        id = "jitendex",
        name = "Jitendex",
        description = "Fuller English definitions, with example sentences. Takes over from the English edition of JMdict.",
        url = "https://github.com/stephenmk/stephenmk.github.io/releases/latest/download/jitendex-yomitan.zip",
        megabytes = 39,
        titlePrefix = "Jitendex",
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

    /** Recommended alongside the learner's choice of dictionary. */
    val DEFAULTS = ENTRIES.filter { it.recommended }

    private fun edition(code: String, name: String, size: Number) = Entry(
        id = "jmdict-$code",
        name = name,
        description = "Japanese–$name dictionary.",
        url = "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMdict_${name.lowercase()}.zip",
        megabytes = size,
        titlePrefix = if (code == "en") "JMdict" else "JMdict ($name)",
        recommended = false,
        language = code,
    )

    val ENGLISH = edition("en", "English", 16)
    val JMDICT = listOf(
        edition("nl", "Dutch", 3.1),
        ENGLISH,
        edition("fr", "French", 0.6),
        edition("de", "German", 6.4),
        edition("hu", "Hungarian", 1.8),
        edition("ru", "Russian", 3.5),
        edition("sl", "Slovenian", 0.3),
        edition("es", "Spanish", 1.3),
        edition("sv", "Swedish", 0.4),
    )

    /** Both the original bundled English zip and the current English download have no language suffix. */
    fun jmdict(title: String): Entry? {
        if (!title.startsWith("JMdict")) return null
        val name = title.substringBefore(" [")
        return JMDICT.firstOrNull { it.titlePrefix == name }
    }

    /** Imported dictionaries without a known definition language keep their own sense order. */
    fun hasEnglishDefinitions(title: String) = jmdict(title) == ENGLISH || title.startsWith(JITENDEX.titlePrefix)

    fun installed(entry: Entry, dictionaries: List<DictionaryInfo>): DictionaryInfo? =
        dictionaries.firstOrNull {
            if (entry.language != null) jmdict(it.title) == entry else it.title.startsWith(entry.titlePrefix)
        }

    /** A new translation takes precedence over English. English can still supply missing words.
     * Jitendex replaces only the English JMdict. Leave the user's other dictionaries in order. */
    fun place(database: DictionaryDatabase, added: DictionaryInfo) {
        val edition = jmdict(added.title)
        val jitendex = added.title.startsWith(JITENDEX.titlePrefix)
        if (edition == null && !jitendex) return
        val all = database.dictionaries()
        val english = all.filter { jmdict(it.title) == ENGLISH }
        val fuller = installed(JITENDEX, all)
        if (jitendex) english.forEach { database.setEnabled(it.id, false) }
        if (edition == ENGLISH && fuller?.enabled == true) database.setEnabled(added.id, false)

        val before = all.indexOfFirst { other ->
            other.title.startsWith(JMNEDICT.titlePrefix) ||
                (other in english && (jitendex || edition != ENGLISH)) ||
                (other == fuller && !jitendex && edition != ENGLISH)
        }
        if (before >= 0) {
            val from = all.indexOfFirst { it.id == added.id }
            if (from > before) database.move(added.id, before - from)
        }
    }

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
