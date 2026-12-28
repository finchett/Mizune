@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.mizune.subs

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.*
import platform.Foundation.NSString
import platform.Foundation.create

actual class PictureLines

internal actual object TextDecoding {
    private fun encoding(name: String): UInt {
        val tag = CFStringCreateWithCString(null, name, kCFStringEncodingUTF8) ?: return UInt.MAX_VALUE
        return try {
            CFStringConvertIANACharSetNameToEncoding(tag)
        } finally {
            CFRelease(tag)
        }
    }

    actual fun supported(names: List<String>) = names.firstOrNull { encoding(it) != UInt.MAX_VALUE }

    actual fun decode(bytes: ByteArray, offset: Int, charset: String, strict: Boolean): String? {
        if (offset == bytes.size) return ""
        val code = CFStringConvertEncodingToNSStringEncoding(encoding(charset))
        val decoded = bytes.usePinned {
            NSString.create(bytes = it.addressOf(offset), length = (bytes.size - offset).toULong(), encoding = code)
        }
        return decoded?.toString() ?: if (strict) null else bytes.decodeToString(offset)
    }
}

// The ranges used to vote on a subtitle's language. Each script remains one
// capture group, so mixed-script lines use the same voting rules on iOS.
internal actual fun scriptRegex(pattern: String): Regex {
    val ranges = mapOf(
        "Hiragana" to "ぁ-ゖゝ-ゟ", "Katakana" to "ァ-ヺヽ-ヿㇰ-ㇿｦ-ﾝ",
        "Han" to "[㐀-䶿一-鿿豈-﫿々]", "Hangul" to "[ᄀ-ᇿㄱ-ㆎ가-힣]",
        "Cyrillic" to "[\u0400-\u052F]", "Arabic" to "[\u0620-\u063F\u0641-\u064A\u066E-\u06D3]",
        "Thai" to "[ก-๎]", "Devanagari" to "[\u0900-\u0963]",
        "Latin" to "[a-zA-ZÀ-ÖØ-öø-ɏḀ-ỿ]",
    )
    return Regex(ranges.entries.fold(pattern) { result, (name, range) ->
        result.replace("\\p{sc=$name}", range)
    })
}
