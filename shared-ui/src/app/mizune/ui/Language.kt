package app.mizune.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mizune.subs.SubtitleFiles
import org.json.JSONObject

/** One display language per app. Changing it also updates labels in open Compose windows. */
object InterfaceLanguage {
    val options = mapOf("en" to "English", "es" to "Español")
    var current by mutableStateOf("en")

    fun resolve(preference: String?, deviceLanguage: String): String =
        preference?.takeIf { it in options } ?: deviceLanguage.takeIf { it in options } ?: "en"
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
