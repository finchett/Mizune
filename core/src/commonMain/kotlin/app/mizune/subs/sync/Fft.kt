package app.mizune.subs.sync

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** An in-place radix-2 FFT of complex numbers held as [re] and [im], whose size is a power of two. */
internal object Fft {
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        val n = re.size
        require(n == im.size && n > 0 && n and (n - 1) == 0) { "size must be a power of two" }
        // bit-reversed order
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var length = 2
        while (length <= n) {
            val angle = (if (inverse) 2 else -2) * PI / length
            val stepRe = cos(angle)
            val stepIm = sin(angle)
            var start = 0
            while (start < n) {
                var wRe = 1.0
                var wIm = 0.0
                val half = length / 2
                for (k in 0 until half) {
                    val a = start + k
                    val b = a + half
                    val xRe = re[b] * wRe - im[b] * wIm
                    val xIm = re[b] * wIm + im[b] * wRe
                    re[b] = re[a] - xRe
                    im[b] = im[a] - xIm
                    re[a] += xRe
                    im[a] += xIm
                    val nextRe = wRe * stepRe - wIm * stepIm
                    wIm = wRe * stepIm + wIm * stepRe
                    wRe = nextRe
                }
                start += length
            }
            length = length shl 1
        }
        if (inverse) for (i in 0 until n) {
            re[i] /= n
            im[i] /= n
        }
    }

    fun sizeFor(length: Int): Int {
        var n = 1
        while (n < length) n = n shl 1
        return n
    }
}
