package app.mizune.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiLauncherTest {
    @Test fun knowsAnkisProcesses() {
        // the launcher's Python, on a Mac and on Windows
        assertTrue(AnkiLauncher.isAnki("/Users/a/Library/Application Support/AnkiProgramFiles/.venv/bin/python", "-c import aqt, sys; sys.argv[0] = 'Anki'; aqt.run()"))
        assertTrue(AnkiLauncher.isAnki("C:\\\\Users\\\\a\\\\AppData\\\\Local\\\\AnkiProgramFiles\\\\.venv\\\\Scripts\\\\pythonw.exe", ""))
        // older Anki, as the app itself
        assertTrue(AnkiLauncher.isAnki("/Applications/Anki.app/Contents/MacOS/anki", ""))
        assertTrue(AnkiLauncher.isAnki("C:\\\\Program Files\\\\Anki\\\\anki.exe", ""))
        assertTrue(AnkiLauncher.isAnki("/usr/bin/python3", "-c import aqt; aqt.run()"))

        assertFalse(AnkiLauncher.isAnki("/Applications/Mizune.app/Contents/MacOS/Mizune", ""))
        assertFalse(AnkiLauncher.isAnki("/usr/bin/python3", "-m http.server"))
    }
}
