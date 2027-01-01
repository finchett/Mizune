package app.mizune.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.LayoutDirection
import app.mizune.subs.SubtitleFiles
import org.json.JSONObject

/** One display language per app. Changing it also updates labels in open Compose windows. */
object InterfaceLanguage {
    private val codes = listOf("ar", "zh", "nl", "en", "fr", "de", "hi", "hu", "id", "it", "ko", "pl", "pt", "ru", "sl", "es", "sv", "th", "tr", "uk", "vi")
    val options = codes.associateWith { code ->
        if (code == "zh") "简体中文" else SubtitleFiles.language(code)!!.native
    }
    private val languageTag = Regex("[a-z]{2}([-_][a-z0-9]{1,8})*", RegexOption.IGNORE_CASE)
    var current by mutableStateOf("en")

    val direction: LayoutDirection get() = if (current == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr

    /** The preferred region/script to expose to platform locale APIs for an explicit selection. */
    fun tag(code: String): String = when (code) {
        "pt" -> "pt-BR"
        "zh" -> "zh-Hans"
        else -> code
    }

    private fun supportedCode(tag: String): String? {
        val clean = tag.trim().takeIf(languageTag::matches) ?: return null
        val code = clean.substringBefore('-').substringBefore('_').lowercase()
        return (if (code == "in") "id" else code).takeIf { it in options }
    }

    fun preferred(tags: Iterable<String>): String? = tags.firstNotNullOfOrNull(::supportedCode)

    fun resolve(preference: String?, deviceTags: Iterable<String>): String =
        preference?.let(::supportedCode) ?: preferred(deviceTags) ?: "en"
}

fun languageLabel(code: String): String = SubtitleFiles.language(code)?.let { tr(it.name) } ?: code

private val catalogues = (InterfaceLanguage.options.keys - "en").associateWith { language ->
    lazy {
        val json = InterfaceLanguage::class.java.getResourceAsStream("/app/mizune/i18n/$language.json")
        json?.bufferedReader()?.use { JSONObject(it.readText()) }
    }
}

private val argument = Regex("""\{(\d+)\}""")

/** Only application messages go through the catalogue. Substitute user text once, after translation. */
fun tr(english: String, vararg values: Any?): String {
    val message = catalogues[InterfaceLanguage.current]?.value?.optString(english, english) ?: english
    if (values.isEmpty()) return message
    return argument.replace(message) { match -> values.getOrNull(match.groupValues[1].toIntOrNull() ?: -1)?.toString() ?: match.value }
}
