package app.mizune.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import app.mizune.subs.PICTURE_MARGIN
import app.mizune.subs.SubtitleImage
import app.mizune.subs.TextRecognizer
import java.io.File

/** Tesseract's C API, as much of it as reading subtitle pictures needs. */
@Suppress("FunctionName")
internal interface TesseractLib : Library {
    fun TessBaseAPICreate(): Pointer
    fun TessBaseAPIInit3(handle: Pointer, dataPath: String, language: String): Int
    fun TessBaseAPISetPageSegMode(handle: Pointer, mode: Int)
    fun TessBaseAPISetVariable(handle: Pointer, name: String, value: String): Int
    fun TessBaseAPISetImage(handle: Pointer, data: ByteArray, width: Int, height: Int, bytesPerPixel: Int, bytesPerLine: Int)
    fun TessBaseAPISetRectangle(handle: Pointer, left: Int, top: Int, width: Int, height: Int)
    fun TessBaseAPIGetUTF8Text(handle: Pointer): Pointer?
    fun TessDeleteText(text: Pointer)
    fun TessBaseAPIEnd(handle: Pointer)
    fun TessBaseAPIDelete(handle: Pointer)

    companion object {
        val INSTANCE: TesseractLib by lazy {
            // as with libmpv, Linux has the plain name only with the -dev package; 4 is what the
            // AppImage bundles, from Ubuntu 22.04
            val names = bundled()?.let(::listOf) ?: listOf("tesseract", "libtesseract.so.5", "libtesseract.so.4")
            names.drop(1).fold(runCatching { Native.load(names[0], TesseractLib::class.java) }) { loaded, name ->
                loaded.recoverCatching { Native.load(name, TesseractLib::class.java) }
            }.getOrThrow()
        }

        /**
         * The libtesseract packaged with the app, if this is a packaged build; else the system's.
         * On Windows its libraries (Leptonica and the image codecs) sit beside it, where loading it
         * by its full path finds them.
         */
        private fun bundled(): String? {
            val dir = System.getProperty("compose.application.resources.dir") ?: return null
            return listOf("libtesseract.5.dylib", "libtesseract-5.dll").map { File(dir, it) }.firstOrNull { it.isFile }?.path
        }
    }
}

/**
 * Reads subtitle pictures with Tesseract in one [model] ("eng", "jpn"). Holds native memory:
 * [close] it when done. Not thread-safe; one per reading thread.
 */
class TesseractRecognizer(dataDir: File, private val model: String) : TextRecognizer {
    private val lib = TesseractLib.INSTANCE
    private val handle = lib.TessBaseAPICreate()

    init {
        if (lib.TessBaseAPIInit3(handle, dataDir.path, model) != 0) {
            lib.TessBaseAPIDelete(handle)
            error("Tesseract couldn't load the $model model")
        }
        lib.TessBaseAPISetPageSegMode(handle, PSM_SINGLE_BLOCK)
        // subtitle pictures carry no resolution; this is about what their text size corresponds to
        lib.TessBaseAPISetVariable(handle, "user_defined_dpi", "300")
    }

    override fun read(image: SubtitleImage): String {
        lib.TessBaseAPISetImage(handle, image.pixels, image.width, image.height, 1, image.width)
        val block = text()
        // Block segmentation sometimes drops a whole line of Arabic. Retry just the text
        // rectangle as a single line, keeping block mode for normal and multi-line subtitles.
        val margin = PICTURE_MARGIN
        if (model != "ara" || block.isNotBlank() || minOf(image.width, image.height) <= 2 * margin) return block
        lib.TessBaseAPISetPageSegMode(handle, PSM_RAW_LINE)
        return try {
            lib.TessBaseAPISetRectangle(handle, margin, margin, image.width - 2 * margin, image.height - 2 * margin)
            text()
        } finally {
            lib.TessBaseAPISetPageSegMode(handle, PSM_SINGLE_BLOCK)
        }
    }

    private fun text(): String {
        val text = lib.TessBaseAPIGetUTF8Text(handle) ?: return ""
        return try { text.getString(0, "UTF-8") } finally { lib.TessDeleteText(text) }
    }

    override fun close() {
        lib.TessBaseAPIEnd(handle)
        lib.TessBaseAPIDelete(handle)
    }

    companion object {
        private const val PSM_SINGLE_BLOCK = 6
        private const val PSM_RAW_LINE = 13
    }
}
