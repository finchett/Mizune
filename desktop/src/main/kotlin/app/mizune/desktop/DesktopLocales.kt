package app.mizune.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.ptr.IntByReference
import java.util.Locale

/** Preferred UI languages in system order, with the JVM's display locale as a fallback. */
internal object DesktopLocales {
    private val preferred by lazy {
        runCatching {
            when {
                isMac -> macPreferred()
                isWindows -> windowsPreferred()
                isLinux -> System.getenv("LANGUAGE").orEmpty().split(':').map { it.substringBefore('.') }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    val tags: List<String>
        get() = preferred + Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag()

    private fun macPreferred(): List<String> {
        val framework = NativeLibrary.getInstance("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
        val languages = framework.getFunction("CFLocaleCopyPreferredLanguages").invokePointer(emptyArray())
            ?: return emptyList()
        try {
            val count = framework.getFunction("CFArrayGetCount").invokeLong(arrayOf(languages))
            val at = framework.getFunction("CFArrayGetValueAtIndex")
            val copy = framework.getFunction("CFStringGetCString")
            return Memory(128).use { buffer ->
                (0L until count).mapNotNull { index ->
                    val tag = at.invokePointer(arrayOf(languages, index))
                    // kCFStringEncodingUTF8
                    if (copy.invokeInt(arrayOf(tag, buffer, buffer.size(), 0x08000100)) and 0xff != 0) {
                        buffer.getString(0, "UTF-8")
                    } else null
                }
            }
        } finally {
            framework.getFunction("CFRelease").invokeVoid(arrayOf(languages))
        }
    }

    private fun windowsPreferred(): List<String> {
        val read = NativeLibrary.getInstance("kernel32").getFunction("GetUserPreferredUILanguages")
        val count = IntByReference()
        val length = IntByReference()
        val languageNames = 8 // MUI_LANGUAGE_NAME
        if (read.invokeInt(arrayOf(languageNames, count, null, length)) == 0 || length.value <= 1) return emptyList()
        return Memory(length.value.toLong() * Native.WCHAR_SIZE).use { buffer ->
            if (read.invokeInt(arrayOf(languageNames, count, buffer, length)) == 0) return@use emptyList()
            // Windows returns a sequence of null-delimited UTF-16 strings with a second null at the end.
            buffer.getCharArray(0, length.value).concatToString().split('\u0000').filter(String::isNotEmpty)
        }
    }
}
