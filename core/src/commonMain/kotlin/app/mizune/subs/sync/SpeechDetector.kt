package app.mizune.subs.sync

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * How likely each 10 ms of a sound track is to be speech, from its samples, fed in as they're
 * decoded. It needs no model: it follows the loudness of the band speech is in (about 250 to
 * 3,500 Hz) against the quietest the track has lately been there, and how much of the sound is in
 * that band. Music and effects fool it now and then, but lining up subtitles only needs it to be
 * right more often than not, over a whole episode.
 */
class SpeechDetector(private val sampleRate: Int) {
    private val hop = max(1, sampleRate / FRAMES_PER_SECOND)
    private val window = hop * 2
    private val size = Fft.sizeFor(window)
    private val hann = DoubleArray(window) { 0.5 - 0.5 * cos(2 * PI * it / (window - 1)) }
    private val low = (250.0 * size / sampleRate).toInt().coerceIn(1, size / 2)
    private val high = (3500.0 * size / sampleRate).toInt().coerceIn(low + 1, size / 2)
    private val buffer = DoubleArray(window)
    private var filled = 0
    private val re = DoubleArray(size)
    private val im = DoubleArray(size)

    private val levels = ArrayList<Float>()
    private val shares = ArrayList<Float>()

    /** Mono samples from -1 to 1. */
    fun feed(samples: FloatArray, count: Int = samples.size) {
        for (i in 0 until count) {
            buffer[filled++] = samples[i].toDouble()
            if (filled == window) {
                frame()
                // the next window starts a hop on
                buffer.copyInto(buffer, 0, hop, window)
                filled = window - hop
            }
        }
    }

    /** Mono 16-bit samples. */
    fun feed(samples: ShortArray, count: Int = samples.size) {
        val floats = FloatArray(count) { samples[it] / 32768f }
        feed(floats)
    }

    private fun frame() {
        for (i in 0 until size) {
            re[i] = if (i < window) buffer[i] * hann[i] else 0.0
            im[i] = 0.0
        }
        Fft.transform(re, im)
        var band = 0.0
        var all = 0.0
        for (k in 1..size / 2) {
            val power = re[k] * re[k] + im[k] * im[k]
            all += power
            if (k in low..high) band += power
        }
        levels += (10 * ln(band + 1e-10) / LN10).toFloat()
        shares += if (all > 0) (band / all).toFloat() else 0f
    }

    /** The likelihood of speech in each 10 ms, from 0 to 1. */
    fun finish(): FloatArray {
        val n = levels.size
        if (n == 0) return FloatArray(0)
        // the noise floor: the quietest the band has been over the last few seconds, which rises
        // slowly through music and drops at once into a pause
        val floor = FloatArray(n)
        var noise = levels[0]
        for (i in 0 until n) {
            val level = levels[i]
            noise = if (level < noise) level else min(level, noise + FLOOR_RISE)
            floor[i] = noise
        }
        val raw = FloatArray(n) { i ->
            val above = levels[i] - max(floor[i], SILENCE_DB)
            val loud = 1 / (1 + exp(-(above - ABOVE_FLOOR_DB) / 2.5)).toFloat()
            val inBand = ((shares[i] - 0.35f) / 0.4f).coerceIn(0f, 1f)
            loud * (0.4f + 0.6f * inBand)
        }
        // words run on through the gaps between syllables
        val smooth = FloatArray(n)
        var sum = 0f
        for (i in 0 until n) {
            sum += raw[i]
            if (i >= SMOOTHING) sum -= raw[i - SMOOTHING]
            smooth[i] = sum / min(i + 1, SMOOTHING)
        }
        val shift = SMOOTHING / 2
        return FloatArray(n) { smooth[min(n - 1, it + shift)] }
    }

    companion object {
        const val FRAMES_PER_SECOND = 100
        private const val LN10 = 2.302585092994046
        /** How far the floor rises each frame, in dB: about 6 dB a second. */
        private const val FLOOR_RISE = 0.06f
        /** How far above the floor speech is, in dB, at even odds. */
        private const val ABOVE_FLOOR_DB = 9.0
        /** Below this the floor is taken to be: digital silence isn't a floor speech has to clear by much. */
        private const val SILENCE_DB = -35f
        private const val SMOOTHING = 15
    }
}
