package app.mizune.dictionary

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.openZip
import okio.use

actual abstract class ZipSource internal constructor(internal val path: String)
internal class AppleZip(path: String) : ZipSource(path)

internal actual fun readZip(source: ZipSource, entry: (path: String, read: () -> ByteArray) -> Unit) {
    val zip = FileSystem.SYSTEM.openZip(source.path.toPath())
    // Read a single bank at a time. Nothing from the archive is extracted to the file system.
    for (path in zip.listRecursively("/".toPath()).filter { zip.metadata(it).isRegularFile }
        .sortedBy { it.name != "index.json" }) {
        entry(path.toString()) {
            val limit = 64L * 1024 * 1024
            require((zip.metadata(path).size ?: 0) <= limit) { "Dictionary bank is too large" }
            zip.source(path).buffer().use { input ->
                require(!input.request(limit + 1)) { "Dictionary bank is too large" }
                input.readByteArray()
            }
        }
    }
}
