package app.mizune.subs.sync

import app.mizune.subs.Cue
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lines subtitles up with a video. Both are turned into what's said when, 100 times a second: the
 * subtitles by when a line is on screen, the video by [SpeechDetector] on its sound or by the
 * timing of a track of its own (one in another language is timed to the same speech).
 *
 * First the whole file is moved: every shift up to ten minutes either way is scored at once, as a
 * cross-correlation done with an FFT, and so is each common frame-rate change (a file made for
 * 25 frames a second plays fast against 23.976). Then a cut or an added scene is allowed for: the
 * lines are let move a little more, part by part, where that fits the video clearly better, at a
 * cost for each new part so that noise doesn't split them.
 */
object SubtitleSync {
    const val RATE = SpeechDetector.FRAMES_PER_SECOND

    /** From the [first] line on, each line moves [shift] seconds (after the file's [Result.scale]). */
    data class Part(val first: Int, val shift: Double)

    /**
     * How a file is moved: its times are multiplied by [scale], then moved by each part's shift.
     * [confidence] is how far the best fit stands out from the rest (higher is surer), and
     * [before] and [after] how much of the lines' time is on speech, from 0 to 1, before and after.
     * [against] says what it was lined up with: "" for the video's speech, or another track's name.
     */
    data class Result(
        val scale: Double,
        val parts: List<Part>,
        val confidence: Double = 0.0,
        val before: Double = 0.0,
        val after: Double = 0.0,
        val against: String = "",
    ) {
        /** [cues], moved; signs move with the lines around them. */
        fun apply(cues: List<Cue>): List<Cue> {
            if (parts.isEmpty()) return cues
            return inOriginalOrder(cues).sortedBy { it.start }
        }

        /** Retimed cues in source order, so a preview can track each cue through a correction. */
        fun inOriginalOrder(cues: List<Cue>): List<Cue> {
            if (parts.isEmpty()) return cues
            return cues.mapIndexed { index, cue ->
                val shift = parts.last { it.first <= index }.shift
                cue.copy(start = cue.start * scale + shift, end = cue.end * scale + shift)
            }
        }

        /** Whether it moves nothing worth speaking of. */
        val unmoved: Boolean get() = abs(scale - 1) < 1e-6 && parts.all { abs(it.shift) < 0.05 }

        /** What it did, for a menu: "2.4 s later", "in 3 parts, up to 20.1 s", "1.3 s earlier, to this video's frame rate". */
        fun describe(translate: (String) -> String = { it }): String {
            if (unmoved) return translate("already in time")
            val words = mutableListOf<String>()
            if (parts.size > 1) {
                words += translate("in {0} parts, up to {1} s")
                    .replace("{0}", parts.size.toString())
                    .replace("{1}", format(parts.maxOf { abs(it.shift) }))
            } else if (abs(parts.single().shift) >= 0.05) {
                val shift = parts.single().shift
                words += translate(if (shift > 0) "{0} s later" else "{0} s earlier")
                    .replace("{0}", format(abs(shift)))
            }
            if (abs(scale - 1) > 1e-6) words += translate("to this video's frame rate")
            return words.joinToString(", ")
        }

        /** Kept beside a file as text, to read back with [decode]. */
        fun encode(): String = buildString {
            append("sync 1\n")
            append(scale).append('\n')
            for (part in parts) append(part.first).append(' ').append(part.shift).append('\n')
            append("on ").append(before).append(' ').append(after).append('\n')
            if (against.isNotEmpty()) append("against ").append(against.replace('\n', ' ')).append('\n')
        }

        companion object {
            fun decode(text: String): Result? {
                val lines = text.lines().filter { it.isNotBlank() }
                if (lines.firstOrNull() != "sync 1") return null
                val scale = lines.getOrNull(1)?.toDoubleOrNull() ?: return null
                var before = 0.0
                var after = 0.0
                var against = ""
                val parts = ArrayList<Part>()
                for (line in lines.drop(2)) when {
                    line.startsWith("on ") -> line.removePrefix("on ").split(' ').let {
                        before = it.getOrNull(0)?.toDoubleOrNull() ?: 0.0
                        after = it.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                    }
                    line.startsWith("against ") -> against = line.removePrefix("against ")
                    else -> {
                        val (first, shift) = line.split(' ').takeIf { it.size == 2 } ?: return null
                        parts += Part(first.toIntOrNull() ?: return null, shift.toDoubleOrNull() ?: return null)
                    }
                }
                return Result(scale, parts.ifEmpty { listOf(Part(0, 0.0)) }, before = before, after = after, against = against)
            }
        }
    }

    /** When a line is on screen, 100 times a second: 1 while one is, 0 between. Signs aren't counted, as they aren't said. */
    fun timing(cues: List<Cue>, length: Int = frames(cues.maxOfOrNull { it.end } ?: 0.0) + 1): FloatArray {
        val signal = FloatArray(length)
        for (cue in cues) {
            if (cue.sign) continue
            val from = frames(cue.start).coerceIn(0, length)
            val to = frames(cue.end).coerceIn(from, length)
            for (i in from until to) signal[i] = 1f
        }
        return signal
    }

    /**
     * How to move [cues] to line up with [reference] (speech from 0 to 1, 100 times a second, as
     * from [SpeechDetector] or [timing]), or null when nothing fits clearly enough to trust.
     */
    fun align(reference: FloatArray, cues: List<Cue>): Result? {
        val lines = cues.withIndex().filter { (_, cue) -> !cue.sign && cue.end > cue.start }
        if (lines.size < MIN_LINES || reference.size < RATE * 30) return null
        val mean = reference.average().toFloat()
        val centred = FloatArray(reference.size) { reference[it] - mean }
        val refSpectrum = spectrum(centred, Fft.sizeFor(reference.size + frames(cues.maxOf { it.end } * RATIOS.max()) + 2))

        // the whole file, at each frame rate
        var best: Fit? = null
        var plain: Fit? = null
        for (ratio in RATIOS) {
            val fit = correlate(refSpectrum, reference.size, lines.map { it.value }, ratio) ?: continue
            if (ratio == 1.0) plain = fit
            if (best == null || fit.score > best.score) best = fit
        }
        // another frame rate only when it fits clearly better
        val chosen = if (plain != null && best != null && best.ratio != 1.0 && best.score < plain.score * RATIO_MARGIN) plain else best
        chosen ?: return null
        if (chosen.confidence < MIN_CONFIDENCE) return null

        val starts = IntArray(lines.size) { frames(lines[it].value.start * chosen.ratio) + chosen.shift }
        val ends = IntArray(lines.size) { frames(lines[it].value.end * chosen.ratio) + chosen.shift }
        val sums = DoubleArray(reference.size + 1)
        for (i in reference.indices) sums[i + 1] = sums[i] + centred[i]
        fun score(line: Int, move: Int): Double {
            val from = (starts[line] + move).coerceIn(0, reference.size)
            val to = (ends[line] + move).coerceIn(0, reference.size)
            return sums[to] - sums[from]
        }

        // part by part
        val moves = splitMoves(lines.size, ::score)
        // each part, to the frame
        val parts = ArrayList<Part>()
        var line = 0
        while (line < lines.size) {
            var last = line
            while (last + 1 < lines.size && moves[last + 1] == moves[line]) last++
            var bestMove = moves[line]
            var bestScore = Double.NEGATIVE_INFINITY
            for (move in moves[line] - STEP..moves[line] + STEP) {
                var total = 0.0
                for (i in line..last) total += score(i, move)
                if (total > bestScore) {
                    bestScore = total
                    bestMove = move
                }
            }
            parts += Part(lines[line].index, (chosen.shift + bestMove).toDouble() / RATE)
            line = last + 1
        }
        // a part starts at a line; signs before it go with it
        val result = Result(chosen.ratio, parts.mapIndexed { i, part -> if (i == 0) part.copy(first = 0) else part }, chosen.confidence)
        val before = onSpeech(reference, cues)
        val after = onSpeech(reference, result.apply(cues))
        return result.copy(before = before, after = after)
    }

    /**
     * Compare actual cue starts before falling back to speech overlap. Adjacent subtitles can
     * have no gaps at all, and translations often split or merge lines. Neither cue lengths
     * nor matching line numbers are required for their starts to agree on a shift.
     */
    fun alignTracks(study: List<Cue>, translation: List<Cue>, signal: FloatArray = timing(study)): Result? {
        val target = starts(study)
        val source = starts(translation)
        val count = minOf(target.size, source.size)
        if (count < 3) return null
        var best: Fit? = null
        // A few lines only justify a precise common offset, not an inferred frame rate.
        for (ratio in if (count < 6) listOf(1.0) else RATIOS) {
            val fit = matchStarts(target, source, ratio, radius = if (count < 6) 3 else RATE / 5)
            // A tiny rate change on a short clip is indistinguishable from rounding.
            if (best == null || fit.score > best.score * RATIO_MARGIN) best = fit
        }
        val fit = checkNotNull(best)
        val clear = when {
            count < 6 -> fit.score == count.toDouble() && fit.confidence > 1.0
            count < 20 -> fit.score >= count * 0.8 && fit.confidence >= 1.5
            else -> fit.score >= count * 0.55 && fit.confidence > 1.25
        }
        val sections = if (count >= 40 && fit.score < count * 0.85) matchSections(study, translation, signal.size, fit) else null
        val result = sections ?: if (clear) Result(fit.ratio, listOf(Part(0, fit.shift.toDouble() / RATE)), fit.confidence) else null
        if (result != null) {
            return result.copy(before = onSpeech(signal, translation), after = onSpeech(signal, result.apply(translation)))
        }
        // Speech overlap is a last resort for very different segmentation. Frequent jumps
        // can make unrelated episodes appear to agree, so require sustained sections.
        return align(signal, translation)?.takeIf { it.confidence >= 7.0 && it.parts.size <= maxOf(1, count / 30) }
    }

    // Collapse simultaneous lines so one burst of overlapping captions cannot win the vote.
    private fun starts(cues: List<Cue>): List<Double> = buildList {
        for (cue in cues) {
            if (!cue.sign && cue.end > cue.start && (isEmpty() || cue.start - last() >= 0.5)) add(cue.start)
        }
    }

    private fun matchStarts(target: List<Double>, source: List<Double>, ratio: Double, radius: Int): Fit {
        val reach = MAX_SHIFT_SECONDS * RATE
        val votes = IntArray(2 * reach + 1)
        var first = 0
        for (time in source) {
            val start = time * ratio
            while (first < target.size && target[first] < start - MAX_SHIFT_SECONDS) first++
            for (i in first until target.size) {
                val shift = frames(target[i] - start)
                if (shift > reach) break
                votes[reach + shift]++
            }
        }
        // Within 200 ms either way, each start can agree with at most one other start.
        val totals = IntArray(votes.size)
        var sum = 0
        var peak = 0
        for (i in 0 until votes.size + radius) {
            if (i < votes.size) sum += votes[i]
            if (i > 2 * radius) sum -= votes[i - 2 * radius - 1]
            if (i < radius) continue
            totals[i - radius] = sum
            if (sum > totals[peak]) peak = i - radius
        }
        val matches = totals[peak]
        var second = 0
        for (i in totals.indices) if (abs(i - peak) > RATE) second = maxOf(second, totals[i])
        var remaining = (matches + 1) / 2
        for (i in maxOf(0, peak - radius)..minOf(votes.lastIndex, peak + radius)) {
            remaining -= votes[i]
            if (remaining <= 0) return Fit(ratio, i - reach, matches.toDouble(), matches.toDouble() / maxOf(1, second))
        }
        return Fit(ratio, 0, 0.0, 0.0)
    }

    /**
     * Different releases often have breaks of different lengths. Score a shift by how closely
     * both boundaries of each line agree, subtracting the typical score nearby so that dense
     * dialogue doesn't attract unrelated lines. A change must earn back its cost across many cues.
     */
    private fun matchSections(study: List<Cue>, translation: List<Cue>, length: Int, fit: Fit): Result? {
        val lines = translation.withIndex().filter { !it.value.sign && it.value.end > it.value.start }
        val starts = boundaryScores(study, length) { it.start }
        val ends = boundaryScores(study, length) { it.end }
        val from = IntArray(lines.size) { frames(lines[it].value.start * fit.ratio) + fit.shift }
        val to = IntArray(lines.size) { frames(lines[it].value.end * fit.ratio) + fit.shift }
        fun score(i: Int, move: Int): Double {
            val start = starts.getOrElse(from[i] + move) { 0f }
            val end = ends.getOrElse(to[i] + move) { 0f }
            return start + 0.6 * end
        }

        val cost = 9.0
        val moves = splitMoves(lines.size, ::score, cost) { i -> from[i] - to[i - 1] > 30 * RATE }
        val parts = mutableListOf<Part>()
        var total = 0.0
        for (i in moves.indices) {
            total += score(i, moves[i])
            if (i == 0 || moves[i] != moves[i - 1]) {
                if (i > 0) total -= cost
                parts += Part(if (i == 0) 0 else lines[i].index, (fit.shift + moves[i]).toDouble() / RATE)
            }
        }
        // Random matches get better as more cuts are allowed. Require an advantage after costs.
        val advantage = total / lines.size
        if (advantage < maxOf(0.20, 2.0 / sqrt(lines.size.toDouble()))) return null
        return Result(fit.ratio, parts, fit.confidence)
    }

    private fun boundaryScores(cues: List<Cue>, length: Int, time: (Cue) -> Double): FloatArray {
        val scores = FloatArray(length)
        val radius = RATE / 2
        for (cue in cues) {
            if (cue.sign || cue.end <= cue.start) continue
            val centre = frames(time(cue))
            for (i in maxOf(0, centre - radius)..minOf(length - 1, centre + radius)) {
                scores[i] = maxOf(scores[i], 1f - abs(centre - i).toFloat() / radius)
            }
        }
        val sums = DoubleArray(length + 1)
        for (i in scores.indices) sums[i + 1] = sums[i] + scores[i]
        for (i in scores.indices) {
            val first = maxOf(0, i - 10 * RATE)
            val last = minOf(length, i + 10 * RATE + 1)
            scores[i] -= ((sums[last] - sums[first]) / (last - first)).toFloat()
        }
        return scores
    }

    /** How much of [cues]' time is on speech in [reference]. */
    fun onSpeech(reference: FloatArray, cues: List<Cue>): Double {
        var speech = 0.0
        var total = 0
        for (cue in cues) {
            if (cue.sign) continue
            for (i in frames(cue.start) until frames(cue.end)) {
                total++
                if (i in reference.indices) speech += reference[i]
            }
        }
        return if (total == 0) 0.0 else speech / total
    }

    private class Fit(val ratio: Double, val shift: Int, val score: Double, val confidence: Double)

    private fun correlate(refSpectrum: Pair<DoubleArray, DoubleArray>, refLength: Int, lines: List<Cue>, ratio: Double): Fit? {
        val n = refSpectrum.first.size
        val subs = timing(lines.map { it.copy(start = it.start * ratio, end = it.end * ratio) })
        if (subs.size + refLength > n) return null
        val mean = subs.average().toFloat()
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in subs.indices) re[i] = (subs[i] - mean).toDouble()
        Fft.transform(re, im)
        // conj(subs) × reference: the score of moving the subtitles k frames on is at k
        val (refRe, refIm) = refSpectrum
        for (k in 0 until n) {
            val a = re[k]
            val b = -im[k]
            re[k] = a * refRe[k] - b * refIm[k]
            im[k] = a * refIm[k] + b * refRe[k]
        }
        Fft.transform(re, im, inverse = true)
        val reach = minOf(MAX_SHIFT_SECONDS * RATE, n / 2 - 1)
        var bestShift = 0
        var bestScore = Double.NEGATIVE_INFINITY
        var sum = 0.0
        var squares = 0.0
        var count = 0
        for (shift in -reach..reach) {
            val score = re[if (shift >= 0) shift else n + shift]
            sum += score
            squares += score * score
            count++
            if (score > bestScore) {
                bestScore = score
                bestShift = shift
            }
        }
        val average = sum / count
        val spread = sqrt((squares / count - average * average).coerceAtLeast(1e-12))
        return Fit(ratio, bestShift, bestScore, (bestScore - average) / spread)
    }

    private fun spectrum(signal: FloatArray, n: Int): Pair<DoubleArray, DoubleArray> {
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in signal.indices) re[i] = signal[i].toDouble()
        Fft.transform(re, im)
        return re to im
    }

    /**
     * How far each line moves on from the whole file's shift, in frames: the moves with the best
     * score in all, where each line keeps the last one's move or takes another at a cost.
     */
    private fun splitMoves(
        count: Int,
        score: (Int, Int) -> Double,
        cost: Double = SPLIT_COST,
        longGap: (Int) -> Boolean = { false },
    ): IntArray {
        val reach = SPLIT_REACH_SECONDS * RATE / STEP
        val states = reach * 2 + 1
        fun move(state: Int) = (state - reach) * STEP
        var totals = DoubleArray(states) { score(0, move(it)) }
        // where each line's state came from: the same, or the best of the line before
        val came = Array(count) { IntArray(states) }
        for (line in 1 until count) {
            var bestBefore = 0
            for (s in 1 until states) if (totals[s] > totals[bestBefore]) bestBefore = s
            val next = DoubleArray(states)
            for (s in 0 until states) {
                val previous = if (totals[s] >= totals[bestBefore] - cost) s else bestBefore
                came[line][s] = previous
                next[s] = totals[previous] - if (previous == s) 0.0 else cost
            }
            // A long pause often marks an omitted intro or ad break. Prefer a nearby shift
            // over a jump to distant dialogue. Two sweeps find the best neighbour at linear cost.
            if (longGap(line)) {
                fun sweep(range: IntProgression) {
                    var best = range.first
                    for (s in range) {
                        val distance = abs(s - best) * STEP.toDouble() / RATE
                        val nearby = totals[best] - distance * 0.25
                        if (nearby - 2.0 > next[s]) {
                            next[s] = nearby - 2.0
                            came[line][s] = best
                        }
                        if (totals[s] > nearby) best = s
                    }
                }
                sweep(0 until states)
                sweep(states - 1 downTo 0)
            }
            for (s in 0 until states) next[s] += score(line, move(s))
            totals = next
        }
        val moves = IntArray(count)
        var state = 0
        // ties go to no move at all
        for (s in 0 until states) if (totals[s] > totals[state] || (totals[s] == totals[state] && abs(s - reach) < abs(state - reach))) state = s
        for (line in count - 1 downTo 0) {
            moves[line] = move(state)
            state = came[line][state]
        }
        return moves
    }

    private fun frames(seconds: Double): Int = (seconds * RATE).roundToInt()

    private fun format(seconds: Double): String {
        val tenths = (seconds * 10).roundToInt()
        return "${tenths / 10}.${tenths % 10}"
    }

    /** Frame-rate changes tried: none, PAL speed-up either way, and 24 against 23.976 either way. */
    private val RATIOS = listOf(1.0, 25 / 23.976, 23.976 / 25, 24 / 23.976, 23.976 / 24, 25.0 / 24, 24.0 / 25)
    private const val RATIO_MARGIN = 1.05
    private const val MIN_LINES = 10
    private const val MAX_SHIFT_SECONDS = 600
    /** How sure the whole file's fit has to be: how many spreads its score is above the average shift's. */
    private const val MIN_CONFIDENCE = 6.0
    /** How far a part may move from the rest, and in what steps (frames) the parts are tried. */
    private const val SPLIT_REACH_SECONDS = 90
    private const val STEP = 5
    /** What a new part costs, in frames of speech it has to fit better: about two lines' worth. */
    private const val SPLIT_COST = 180.0
}
