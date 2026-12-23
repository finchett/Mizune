package app.mizune.anki

// AnkiMobile uses a URL callback. There is no local AnkiConnect server on iOS.
actual fun defaultAnkiTransport() = AnkiTransport { _, _ -> throw AnkiUnreachable() }
