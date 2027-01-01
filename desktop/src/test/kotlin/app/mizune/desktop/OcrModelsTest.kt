package app.mizune.desktop

import app.mizune.subs.SubtitleFiles
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class OcrModelsTest {
    private val root = Files.createTempDirectory("mizune-models").toFile()
    private val data = File(root, "data")
    private val cache = File(root, "cache")
    private val japanese = OcrModel.forTrack("jpn")
    private val english = OcrModel.forTrack("en")

    @After
    fun tidy() {
        root.deleteRecursively()
    }

    @Test fun languageTagsChooseTheRightModel() {
        assertEquals("spa", OcrModel.forTrack("es-419").name)
        assertEquals("hun", OcrModel.forTrack("hu-HU").name)
        assertEquals("slv", OcrModel.forTrack("sl-SI").name)
        assertEquals("swe", OcrModel.forTrack("sv-FI").name)
        assertEquals("chi_tra", OcrModel.forTrack("zh-Hant-TW").name)
        assertEquals("chi_sim", OcrModel.forTrack("zh-Hans").name)
        assertEquals(SubtitleFiles.LANGUAGES.map { it.code }.toSet(), OcrModel.all.map { it.code }.toSet())
        assertEquals(OcrModel.all.size, OcrModel.all.map { it.fileName }.toSet().size)
        assertTrue(OcrModel.all.all { it.url.endsWith("/" + it.fileName) && it.blob.matches(Regex("[0-9a-f]{40}")) })
    }

    @Test fun existingEnglishAndJapaneseSurviveAnUpgradeAndCanBeRemoved() {
        val original = testModels(cache, "eng", "jpn")
        val store = OcrModels(data, cache, { _, e -> throw e }) { error("no download expected") }
        store.checkInstalled()
        for (model in listOf(english, japanese)) {
            assertEquals(OcrStatus.Installed, store.status.value[model])
            assertTrue(model.matches(File(store.directory, model.fileName)))
            assertFalse(File(original, model.fileName).exists())
        }
        store.remove(english)
        val reopened = OcrModels(data, cache, { _, e -> throw e })
        reopened.checkInstalled()
        assertEquals(OcrStatus.Available, reopened.status.value[english])
        assertEquals(OcrStatus.Installed, reopened.status.value[japanese])
    }

    @Test fun aFailedDownloadCanBeRetriedAndOnlyVerifiedFilesAreInstalled() {
        val downloads = AtomicInteger()
        val errors = AtomicInteger()
        val store = OcrModels(data, cache, { _, _ -> errors.incrementAndGet() }) { model ->
            when (downloads.incrementAndGet()) {
                1 -> ByteArrayInputStream(byteArrayOf(1))
                2 -> ByteArrayInputStream(ByteArray(model.bytes.toInt()))
                else -> javaClass.getResourceAsStream("/tessdata/" + model.fileName)!!
            }
        }
        store.checkInstalled()
        val file = File(store.directory, english.fileName)
        fun result(): OcrStatus? {
            store.download(english)
            return runBlocking { withTimeout(10_000) { store.status.first { it[english] !is OcrStatus.Downloading }[english] } }
        }
        repeat(2) {
            assertEquals(OcrStatus.Failed, result())
            assertFalse(file.exists())
            assertTrue(store.directory.listFiles().orEmpty().isEmpty())
        }
        assertEquals(OcrStatus.Installed, result())
        assertTrue(english.matches(file))
        assertEquals(2, errors.get())
        store.download(english)
        assertEquals(3, downloads.get())
    }
}
