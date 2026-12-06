package app.mizune.desktop

import app.mizune.browser.ExtensionEngine.AnkiStart
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Starts Anki for a card when it isn't running, for the player and the browser extension: in
 * the background on a Mac, so the video keeps the screen. Anki's launcher (25.07 on) runs Anki
 * as Python from its AnkiProgramFiles folder; older versions run as the app itself.
 */
object AnkiLauncher {

    fun open(): AnkiStart {
        if (running()) return AnkiStart.Running
        return if (launch()) AnkiStart.Opening else AnkiStart.NotFound
    }

    fun running(): Boolean = ProcessHandle.allProcesses().anyMatch { process ->
        val info = process.info()
        isAnki(info.command().orElse(""), info.arguments().map { it.joinToString(" ") }.orElse(""))
    }

    /** Whether a process of [command] with [arguments] is Anki, or its launcher starting it. */
    internal fun isAnki(command: String, arguments: String): Boolean {
        val path = command.replace('\\', '/')
        val name = path.substringAfterLast('/').lowercase()
        return "/AnkiProgramFiles/" in path ||
            "aqt.run()" in arguments ||
            path.endsWith("/Anki.app/Contents/MacOS/anki") ||
            path.endsWith("/Anki.app/Contents/MacOS/launcher") ||
            name == "anki.exe" || name == "anki"
    }

    private val os = System.getProperty("os.name").orEmpty().lowercase()

    private fun launch(): Boolean = when {
        "mac" in os -> MAC_BUNDLES.any { id -> exitsCleanly(listOf("open", "-g", "-b", id)) }
        "win" in os -> windowsAnki()?.let { start(listOf(it.path)) } ?: false
        else -> linuxCommand()?.let(::start) ?: false
    }

    /** Where Anki's installers put it on Windows: for the user (the launcher), or for everyone. */
    private fun windowsAnki(): File? = listOfNotNull(
        System.getenv("LOCALAPPDATA")?.let { File(it, "Programs/Anki/anki.exe") },
        System.getenv("ProgramFiles")?.let { File(it, "Anki/anki.exe") },
        System.getenv("ProgramFiles(x86)")?.let { File(it, "Anki/anki.exe") },
    ).firstOrNull { it.isFile }

    /** `anki` on the path or where the installer links it, else Flathub's. */
    private fun linuxCommand(): List<String>? {
        val home = System.getProperty("user.home")
        val path = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "anki") }
        val linked = listOf(File("/usr/local/bin/anki"), File(home, ".local/bin/anki"))
        (path + linked).firstOrNull { it.isFile && it.canExecute() }?.let { return listOf(it.path) }
        val flatpak = listOf(File("/var/lib/flatpak/app/net.ankiweb.Anki"), File(home, ".local/share/flatpak/app/net.ankiweb.Anki"))
        return if (flatpak.any { it.isDirectory }) listOf("flatpak", "run", "net.ankiweb.Anki") else null
    }

    private fun start(command: List<String>): Boolean = runCatching {
        ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        true
    }.getOrDefault(false)

    private fun exitsCleanly(command: List<String>): Boolean = runCatching {
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
    }.getOrDefault(false)

    /** Anki's launcher, then Anki before it had one. */
    private val MAC_BUNDLES = listOf("net.ankiweb.launcher", "net.ankiweb.dtop")
}
