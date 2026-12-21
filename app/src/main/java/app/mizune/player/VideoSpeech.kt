package app.mizune.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.sync.SpeechDetector
import java.nio.ByteOrder

/**
 * Where speech is in a video's sound, for lining subtitles up with it: Android's own decoder reads
 * the sound track (in the language studied, when the video has one) as fast as it can, and
 * [SpeechDetector] listens to it as it comes. The player's mpv can't be run a second time for it.
 */
object VideoSpeech {
    /** The speech in [uri] (a file's, or a stream's address), 100 times a second, or null when its sound can't be decoded. Blocks. */
    fun listen(context: Context, uri: Uri, language: String, timeoutMs: Long = 10 * 60_000): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (uri.scheme == "http" || uri.scheme == "https") extractor.setDataSource(uri.toString()) else extractor.setDataSource(context, uri, null)
            val audio = (0 until extractor.trackCount).filter { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            val track = audio.firstOrNull { index ->
                SubtitleFiles.codeForTag(extractor.getTrackFormat(index).getString(MediaFormat.KEY_LANGUAGE)) == language
            } ?: audio.firstOrNull() ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            var detector: SpeechDetector? = null
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floats = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val deadline = System.currentTimeMillis() + timeoutMs
            var mono = FloatArray(0)
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val output = decoder.outputFormat
                        channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floats = output.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        detector = detector ?: SpeechDetector(output.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    }
                    out >= 0 -> {
                        val buffer = decoder.getOutputBuffer(out)!!.order(ByteOrder.nativeOrder())
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val listening = detector ?: SpeechDetector(decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)).also { detector = it }
                        val frames = info.size / (channels * if (floats) 4 else 2)
                        if (mono.size < frames) mono = FloatArray(frames)
                        // every channel, averaged into one
                        for (f in 0 until frames) {
                            var sum = 0f
                            for (c in 0 until channels) sum += if (floats) buffer.float else buffer.short / 32768f
                            mono[f] = sum / channels
                        }
                        listening.feed(mono, frames)
                        decoder.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            return listening.finish().takeIf { it.size > SpeechDetector.FRAMES_PER_SECOND * 30 }
                        }
                    }
                }
            }
            return null
        } catch (_: Exception) {
            // a sound track Android has no decoder for (DTS, say): the subtitles go unsynced
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }
}
