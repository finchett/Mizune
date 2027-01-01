package app.mizune.desktop

import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Exact file sizes and Git blob IDs from the pinned tessdata_best tree. */
internal data class OcrModel(val code: String, val name: String, val bytes: Long, val blob: String) {
    val fileName get() = "$name.traineddata"
    val url get() = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/$REVISION/$fileName"

    fun matches(file: File): Boolean {
        if (!file.isFile || file.length() != bytes) return false
        // Git includes the type and byte length in a blob's checksum.
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob $bytes\u0000".toByteArray())
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == blob
    }

    companion object {
        private const val REVISION = "62367fe704461011109aafb29855b0ebb74b6f3d"
        val all = listOf(
            OcrModel("ar", "ara", 12603724, "4b687c7d54c86cf6219aebe781b47284fd5d41f0"),
            OcrModel("zh", "chi_sim", 13077423, "da7fa49ded2895ebe974c6ea3a6cc1af8595f1af"),
            OcrModel("zh", "chi_tra", 12985735, "c1dd109cd5bbec27381f578e9a425cef88466244"),
            OcrModel("nl", "nld", 8903736, "e4d30d0e558bab61d618b60722764a1a30596a04"),
            OcrModel("en", "eng", 15400601, "176dc3220de7db34d3b3aecbfa42043a6038348b"),
            OcrModel("fr", "fra", 3972885, "f73e7dec0669dbac6443d8f83054b8b2a3146729"),
            OcrModel("de", "deu", 8628461, "6dd654880db617f3edfa00bc2ed9c9e3107b8fd0"),
            OcrModel("hi", "hin", 11895564, "bb1e1c2da68a2b56d74fdf49a9dd53e7198b3302"),
            OcrModel("hu", "hun", 12350405, "d2cd8ec070f4341f4cf75bdc7da08755c272ffc1"),
            OcrModel("id", "ind", 8253606, "8df4926187c806b35607519eee0c5a6e970a630a"),
            OcrModel("it", "ita", 8863635, "8a09dcab553d22307b8110af0848ed71e5560cc8"),
            OcrModel("ja", "jpn", 14330109, "d2a8eab80ba3aba7654ac789b82f70b64d1cf051"),
            OcrModel("ko", "kor", 12528128, "c82615b5228c9981c33a0985b32224d97b7fb43a"),
            OcrModel("pl", "pol", 11978867, "6c149bd1f9bc6da3948ebc81be1a0d9de0a597f4"),
            OcrModel("pt", "por", 8159939, "01743fdba931e706f79d86620ce18424036220f2"),
            OcrModel("ru", "rus", 15301764, "702e3c43c863cf3325002c9d2cc38045e01314a9"),
            OcrModel("sl", "slv", 5879151, "28da1ff38ea817481cb38616c9afd26dcafbf6d6"),
            OcrModel("es", "spa", 13570187, "18ceb5679049d25f9e5486a1571359829530e7e0"),
            OcrModel("sv", "swe", 14325549, "3d8beb8153194cda278c055a45cf4d808bc37469"),
            OcrModel("th", "tha", 7614571, "b975c85f60f82febe6f8c5a52a3eb74f3ceb01b9"),
            OcrModel("tr", "tur", 7456265, "297ecddbccd5e597037d2be34043bb0a0c53f3be"),
            OcrModel("uk", "ukr", 10859081, "be88f63252a3d9e81cdac161e11e4e8498129cfa"),
            OcrModel("vi", "vie", 12435550, "28bc301dc848861eb6ba734b866152b2a04732fc"),
        )

        fun supports(code: String) = all.any { it.code == code }

        fun forTrack(tag: String?): OcrModel {
            val code = SubtitleFiles.codeForTag(tag)
            if (code == "zh" && tag.orEmpty().lowercase().split('-', '_').any { it in setOf("hant", "tw", "hk", "mo", "cht") }) {
                return all.first { it.name == "chi_tra" }
            }
            return all.first { it.code == code }
        }
    }
}

internal sealed interface OcrStatus {
    data object Available : OcrStatus
    data object Installed : OcrStatus
    data class Downloading(val percent: Int) : OcrStatus
    data object Failed : OcrStatus
}

/** Shared by setup, settings and playback. Downloading carries on when the screen closes. */
internal class OcrModels(
    dataDir: File,
    cacheDir: File,
    private val logError: (String, Throwable) -> Unit,
    private val open: (OcrModel) -> InputStream = { model ->
        URI(model.url).toURL().openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }.getInputStream()
    },
) {
    val directory = File(dataDir, "tessdata")
    private val legacy = File(cacheDir, "tessdata")
    private val states = MutableStateFlow<Map<OcrModel, OcrStatus>>(emptyMap())
    val status = states.asStateFlow()

    /** Run off the UI thread. Old versions copied the English and Japanese files to the cache on first use. */
    @Synchronized
    fun checkInstalled() {
        if (states.value.isNotEmpty()) return
        states.value = OcrModel.all.associateWith { model ->
            try {
                val file = File(directory, model.fileName)
                val cached = File(legacy, model.fileName)
                when {
                    model.matches(file) -> OcrStatus.Installed
                    model.code in listOf("ja", "en") && model.matches(cached) -> {
                        directory.mkdirs()
                        Files.move(cached.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        OcrStatus.Installed
                    }
                    else -> OcrStatus.Available
                }
            } catch (e: Exception) {
                logError("reading " + model.fileName, e)
                OcrStatus.Failed
            }
        }
    }

    fun ready(track: SubtitleTrack) =
        track.pictures?.isComplete == true || states.value[OcrModel.forTrack(track.language)] == OcrStatus.Installed

    @Synchronized
    fun download(model: OcrModel) {
        when (states.value[model]) {
            OcrStatus.Available, OcrStatus.Failed -> set(model, OcrStatus.Downloading(0))
            else -> return
        }
        Thread({
            try {
                install(model)
                set(model, OcrStatus.Installed)
            } catch (e: Exception) {
                logError("downloading " + model.fileName, e)
                set(model, OcrStatus.Failed)
            }
        }, "download-" + model.name).apply { isDaemon = true }.start()
    }

    private fun set(model: OcrModel, state: OcrStatus) = states.update { it + (model to state) }

    private fun install(model: OcrModel) {
        directory.mkdirs()
        val file = File(directory, model.fileName)
        val part = File.createTempFile(model.name, ".part", directory)
        try {
            open(model).use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        check(done <= model.bytes) { "Larger than expected" }
                        output.write(buffer, 0, n)
                        set(model, OcrStatus.Downloading((done * 100 / model.bytes).toInt()))
                    }
                }
            }
            check(model.matches(part)) { "Incorrect model size or checksum" }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            part.delete()
        }
    }

    @Synchronized
    fun remove(model: OcrModel) {
        if (states.value[model] != OcrStatus.Installed) return
        val file = File(directory, model.fileName)
        if (!file.exists() || file.delete()) set(model, OcrStatus.Available)
        else logError("removing " + model.fileName, IllegalStateException("Could not delete model"))
    }
}
