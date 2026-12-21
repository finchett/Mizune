package app.mizune.subs.sync

import app.mizune.subs.Cue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubtitleSyncTest {
    private val rate = 16000

    /** Five minutes of lines over quiet music: the sound, and the subtitles that time it exactly. */
    private class Episode(val sound: FloatArray, val cues: List<Cue>)

    private fun episode(seed: Int = 4, music: Float = 0.04f, seconds: Int = 300, voice: Double = 1.8): Episode {
        val random = Random(seed)
        val sound = FloatArray(seconds * rate)
        val cues = ArrayList<Cue>()
        var t = 4.0
        while (t < seconds - 10) {
            val length = 0.8 + random.nextDouble() * 2.8
            cues += Cue(t, t + length, "line ${cues.size}")
            // band-limited noise, in syllables
            var low = 0.0
            var high = 0.0
            for (i in (t * rate).toInt() until ((t + length) * rate).toInt()) {
                val white = random.nextDouble() * 2 - 1
                low += (white - low) * 0.5
                high += (low - high) * 0.05
                val syllables = 0.5 + 0.5 * sin(2 * PI * 4.5 * (i / rate.toDouble()))
                sound[i] += ((low - high) * voice * syllables * syllables).toFloat()
            }
            t += length + listOf(0.3, 0.6, 1.0, 1.5, 2.5, 4.0, 7.0)[random.nextInt(7)]
        }
        for (i in sound.indices) {
            val s = i / rate.toDouble()
            sound[i] += music * (sin(2 * PI * 196 * s) + sin(2 * PI * 294 * s) + 0.5 * sin(2 * PI * 392 * s)).toFloat()
            sound[i] += (random.nextDouble() * 2 - 1).toFloat() * music / 4
        }
        return Episode(sound, cues)
    }

    private fun speech(sound: FloatArray): FloatArray = SpeechDetector(rate).apply { feed(sound) }.finish()

    private fun List<Cue>.moved(by: Double, scale: Double = 1.0) = map { it.copy(start = it.start * scale + by, end = it.end * scale + by) }

    @Test
    fun theDetectorHearsTheLinesMoreOftenThanNot() {
        val episode = episode()
        val heard = speech(episode.sound)
        val truth = SubtitleSync.timing(episode.cues, heard.size)
        val agree = heard.indices.count { (heard[it] > 0.5f) == (truth[it] > 0.5f) }
        assertTrue(agree > heard.size * 0.75, "agrees on ${100 * agree / heard.size}%")
    }

    @Test
    fun aFileThatsLateOrEarlyIsMovedBack() {
        val episode = episode()
        val heard = speech(episode.sound)
        for (by in listOf(3.7, -12.25, 95.0)) {
            val result = assertNotNull(SubtitleSync.align(heard, episode.cues.moved(by)), "moved $by")
            assertEquals(1.0, result.scale)
            assertEquals(1, result.parts.size, "moved $by: ${result.parts}")
            assertEquals(-by, result.parts.single().shift, 0.08)
            assertTrue(result.after > result.before)
        }
    }

    @Test
    fun linesAsLoudAsTheMusicStillLineUp() {
        val episode = episode(voice = 0.6)
        val result = assertNotNull(SubtitleSync.align(speech(episode.sound), episode.cues.moved(-6.5)))
        assertEquals(6.5, result.parts.single().shift, 0.08)
    }

    @Test
    fun aFileInTimeStaysPut() {
        val episode = episode()
        val result = assertNotNull(SubtitleSync.align(speech(episode.sound), episode.cues))
        assertTrue(result.unmoved, "${result.parts}")
        assertEquals("already in time", result.describe())
    }

    @Test
    fun aFileForAnotherFrameRateIsStretched() {
        val episode = episode()
        // made for 25 frames a second, so it runs fast against this one's 23.976
        val result = assertNotNull(SubtitleSync.align(speech(episode.sound), episode.cues.moved(1.2, 23.976 / 25)))
        assertEquals(25 / 23.976, result.scale, 1e-9)
        val back = result.apply(episode.cues.moved(1.2, 23.976 / 25))
        for ((moved, exact) in back.zip(episode.cues)) assertEquals(exact.start, moved.start, 0.08)
        assertEquals("1.3 s earlier, to this video's frame rate", result.describe())
    }

    @Test
    fun aSceneTheFileDoesntHaveIsAllowedFor() {
        val episode = episode()
        // 20 seconds of something else at 2:30 in the video
        val cut = 150 * rate
        val random = Random(1)
        val longer = episode.sound.copyOfRange(0, cut) +
            FloatArray(20 * rate) { (random.nextDouble() * 2 - 1).toFloat() * 0.01f } +
            episode.sound.copyOfRange(cut, episode.sound.size)
        val result = assertNotNull(SubtitleSync.align(speech(longer), episode.cues))
        assertEquals(2, result.parts.size, "${result.parts}")
        assertEquals(0.0, result.parts[0].shift, 0.08)
        assertEquals(20.0, result.parts[1].shift, 0.08)
        val split = result.parts[1].first
        assertTrue(episode.cues[split - 1].start < 150 && episode.cues[split].start >= 149, "split at ${episode.cues[split].start}")
        assertEquals("in 2 parts, up to 20.0 s", result.describe())
    }

    @Test
    fun shortContinuousTracksMatchByStartsEvenWithSplitAndMissingLines() {
        val starts = listOf(1.0, 2.3, 5.6, 6.5, 10.7, 14.1, 16.7, 20.1)
        fun lines(times: List<Double>) = times.zipWithNext { a, b -> Cue(a, b, "line") }
        val study = lines(starts)
        val translation = lines(listOf(1.0, 2.35, 5.6, 10.7, 11.9, 14.1, 16.8, 20.1)).moved(4.5)
        assertNull(SubtitleSync.align(SubtitleSync.timing(study), translation))
        val match = assertNotNull(SubtitleSync.alignTracks(study, translation))
        assertEquals(-4.5, match.parts.single().shift, 0.02)
        assertTrue(assertNotNull(SubtitleSync.alignTracks(study, study)).unmoved)
    }

    @Test
    fun cueStartsSurviveDifferentDurationsAndFrameRates() {
        val random = Random(125)
        var t = 6.0
        val study = List(350) {
            val start = t
            t += random.nextDouble(0.8, 5.0)
            Cue(start, t, "study")
        }
        val translation = study.filterIndexed { i, _ -> i % 4 != 0 }.map {
            it.copy(start = it.start + random.nextDouble(-0.12, 0.12), end = it.end - 0.4)
        }.moved(18.0, 23.976 / 25)
        val match = assertNotNull(SubtitleSync.alignTracks(study, translation))
        assertEquals(25 / 23.976, match.scale, 1e-9)
        assertEquals(study[1].start, match.apply(translation).first().start, 0.15)
    }

    @Test
    fun translationTracksFollowChangingDelaysAcrossBreaks() {
        val random = Random(531)
        val study = mutableListOf<Cue>()
        val translation = mutableListOf<Cue>()
        val shifts = listOf(0.35, -2.8, -5.7, -8.6)
        val indices = mutableListOf<Int>()
        var time = 8.0
        for ((section, shift) in shifts.withIndex()) {
            indices += translation.size
            repeat(listOf(25, 160, 160, 65)[section]) { line ->
                val duration = random.nextDouble(0.9, 2.3)
                study += Cue(time, time + duration, "study")
                if (line % 6 != 2) {
                    val start = time - shift + random.nextDouble(-0.13, 0.13)
                    translation += Cue(start, start + duration + random.nextDouble(-0.5, 0.5), "translation")
                }
                time += duration + random.nextDouble(0.4, 2.5)
            }
            time += if (section == 1) 4.0 else 65.0
        }
        val match = assertNotNull(SubtitleSync.alignTracks(study, translation))
        assertEquals(1.0, match.scale)
        assertEquals(4, match.parts.size)
        for ((i, part) in match.parts.withIndex()) {
            assertEquals(shifts[i], part.shift, 0.15)
            assertTrue(abs(indices[i] - part.first) <= 2)
        }
    }

    @Test
    fun isolatedOrUnrelatedStartsAreNotEnoughToMoveATrack() {
        val only = listOf(Cue(1.0, 2.0, "one"))
        assertNull(SubtitleSync.alignTracks(only, only.moved(5.0)))
        val short = listOf(Cue(1.0, 2.0, "a"), Cue(3.2, 4.1, "b"), Cue(5.8, 6.8, "c"))
        val near = short.mapIndexed { i, cue -> cue.copy(start = cue.start + i * 0.12) }
        assertNull(SubtitleSync.alignTracks(short, near))
        assertEquals(-1.5, assertNotNull(SubtitleSync.alignTracks(short, short.moved(1.5))).parts.single().shift)
        assertNull(SubtitleSync.alignTracks(episode(1).cues, episode(2).cues))
        val random = Random(0)
        fun unrelated(): List<Cue> {
            var time = 8.0
            return List(40) {
                val start = time
                val end = time + random.nextDouble(0.7, 2.3)
                time = end + random.nextDouble(3.0)
                Cue(start, end, "line")
            }
        }
        repeat(8) { assertNull(SubtitleSync.alignTracks(unrelated(), unrelated())) }
    }

    @Test
    fun anotherTracksTimingIsAReferenceToo() {
        val episode = episode()
        val reference = SubtitleSync.timing(episode.cues)
        val result = assertNotNull(SubtitleSync.align(reference, episode.cues.moved(2.0)))
        assertEquals(-2.0, result.parts.single().shift, 0.02)
    }

    @Test
    fun aFileForAnotherEpisodeIsLeftAlone() {
        val episode = episode()
        val other = episode(seed = 9).cues
        assertNull(SubtitleSync.align(speech(episode.sound), other))
    }

    @Test
    fun signsMoveWithTheLinesAroundThem() {
        val cues = listOf(Cue(1.0, 2.0, "a"), Cue(1.5, 4.0, "sign", sign = true), Cue(30.0, 31.0, "b"), Cue(31.0, 32.0, "c"))
        val result = SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 0.5), SubtitleSync.Part(2, 10.0)))
        assertEquals(listOf(1.5, 2.0, 40.0, 41.0), result.apply(cues).map { it.start })
    }

    @Test
    fun isKeptAsTextAndReadBack() {
        val result = SubtitleSync.Result(25 / 23.976, listOf(SubtitleSync.Part(0, -1.25), SubtitleSync.Part(40, 18.75)), before = 0.22, after = 0.6, against = "Dialogue (ja)")
        assertEquals(result, SubtitleSync.Result.decode(result.encode()))
        // kept before the figures were
        assertEquals(SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 2.0))), SubtitleSync.Result.decode("sync 1\n1.0\n0 2.0\n"))
        assertNull(SubtitleSync.Result.decode("unsure"))
        assertEquals("in 2 parts, up to 18.8 s, to this video's frame rate", result.describe())
        assertEquals("2.4 s later", SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 2.4))).describe())
    }

    @Test
    fun aMinuteOfSilenceHasNothingToLineUpWith() {
        assertNull(SubtitleSync.align(FloatArray(6000), episode().cues))
        assertTrue(abs(SubtitleSync.onSpeech(FloatArray(6000), episode().cues)) < 1e-9)
    }
}
