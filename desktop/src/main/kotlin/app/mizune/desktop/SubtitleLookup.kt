package app.mizune.desktop

import app.mizune.dictionary.LineWords
import app.mizune.ui.SubtitleLookup

internal fun lineWords(app: DesktopApp, text: String): LineWords = SubtitleLookup(app.lookup, text).split()
