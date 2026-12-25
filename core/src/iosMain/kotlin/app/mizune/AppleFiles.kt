package app.mizune.ios

import app.mizune.dictionary.*
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sync.SpeechDetector
import app.mizune.subs.sync.SubtitleSync
import okio.FileSystem
import okio.Path.Companion.toPath

class AppleFiles(path: String) {
    val study = Study(DictionaryDatabase { AppleSql(path) })

    @Throws(Exception::class)
    fun install(path: String) = study.install(path.substringAfterLast('/'), AppleZip(path))

    /** Stream the temporary PCM recording so long videos do not fill the phone's memory. */
    @Throws(Exception::class)
    fun sync(path: String, lines: String): String {
        val detector = SpeechDetector(16000)
        FileSystem.SYSTEM.read(path.toPath()) {
            val samples = ShortArray(16384)
            while (!exhausted()) {
                var count = 0
                while (count < samples.size && request(2)) samples[count++] = readShortLe()
                if (count == 0) break
                detector.feed(samples, count)
            }
        }
        val cues = Tracks().cues(lines)
        val speech = detector.finish()
        require(speech.size > 3000) { "Mizune needs at least 30 seconds of audio to match the subtitles." }
        val correction = requireNotNull(SubtitleSync.align(speech, cues)) {
            "Mizune could not match the subtitles to the audio."
        }
        return SubtitleTrack("", null, correction.apply(cues)).encoded()
    }

    @Throws(Exception::class)
    fun subtitles(path: String, peek: String): List<String> {
        val tracks = Tracks()
        val name = path.substringAfterLast('/')
        if (!name.endsWith(".zip", ignoreCase = true)) {
            require((FileSystem.SYSTEM.metadata(path.toPath()).size ?: 0L) <= 64L * 1024 * 1024)
            return listOf(tracks.parse(FileSystem.SYSTEM.read(path.toPath()) { readByteArray() }, name, peek))
        }
        return buildList {
            readZip(AppleZip(path)) { file, read ->
                if (file.substringAfterLast('.').lowercase() in SubtitleFiles.SUBTITLE_EXTENSIONS) {
                    add(tracks.parse(read(), file.substringAfterLast('/'), peek))
                }
            }
            require(isNotEmpty()) { "The ZIP file contains no subtitles." }
        }
    }
}
