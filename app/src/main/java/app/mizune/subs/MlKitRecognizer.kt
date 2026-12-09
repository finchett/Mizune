package app.mizune.subs

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

/**
 * Reads subtitle pictures with Google ML Kit's on-device text recognition, its Japanese model
 * bundled in the app. That model reads Latin script as well, so it serves English tracks too
 * ([ImageSubtitles.model] still says which languages have one). Waits for each result on the
 * calling thread, so call [read] off the main thread. [close] it when done.
 */
class MlKitRecognizer : TextRecognizer {
    private val client = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())

    override fun read(image: SubtitleImage): String {
        val bitmap = image.toBitmap()
        try {
            return Tasks.await(client.process(InputImage.fromBitmap(bitmap, 0))).text
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() = client.close()

    private fun SubtitleImage.toBitmap(): Bitmap {
        val colors = IntArray(width * height) { i ->
            val grey = pixels[i].toInt() and 0xFF
            (0xFF shl 24) or (grey shl 16) or (grey shl 8) or grey
        }
        return Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888)
    }
}
