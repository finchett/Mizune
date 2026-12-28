package app.mizune

import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSProcessInfo

actual fun testResource(path: String): ByteArray {
    val folder = NSProcessInfo.processInfo.environment["MIZUNE_TEST_RESOURCES"] as? String
        ?: "src/commonTest/resources"
    return FileSystem.SYSTEM.read(folder.toPath() / path) { readByteArray() }
}
