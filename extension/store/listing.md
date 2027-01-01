# Store listings

What goes into the Chrome Web Store and Firefox Add-ons (AMO) forms. The name, short
description and icon come from `manifest.json`; everything else is pasted from here.

## Both stores

**Name:** Mizune

**Category:** Chrome: Education. Firefox: Language Support, or Photos, Music & Videos.

**Homepage:** https://mizune.app
**Support:** https://github.com/finchett/Mizune/issues
**Privacy policy:** https://mizune.app/privacy/
**Licence (AMO):** Mozilla Public License 2.0

**Summary** (AMO allows 250 characters; Chrome takes the manifest's description, 132 at most,
which this is, at 130):

> Look words up in Japanese subtitles and add them to Anki, on Netflix, YouTube and other sites. With the Mizune app, or on its own.

**Description:**

> Mizune is for learning Japanese from what you watch. On Netflix and YouTube it shows the
> Japanese subtitles as text. Click a word to see its dictionary entry, and
> press a key to add it to Anki with the line it came from, the line's audio and a picture of
> the scene.
>
> What it does:
>
> • Looks words up in the subtitles. Download JMdict in your language, or import a Yomitan
> dictionary. You can add English definitions for words missing from another dictionary.
> • Makes Anki cards through AnkiConnect: the word, its definition, the line, its audio, and a
> still or moving picture. You choose the deck, the note type and what fills each field.
> • Moves by subtitle line from the keyboard: previous line, next line, replay, and pausing at
> the end of each line.
> • Shows a line's translation when you ask for it, from the site's subtitles in a language
> you know.
> • Can copy each line to the clipboard as it starts, for other tools that read it.
>
> It works on its own. If the Mizune app is installed on the same computer, the extension uses
> the app's dictionaries, Anki settings and keys instead of keeping its own.
>
> Mizune is off in a tab until you click its toolbar button there, or press Alt+Shift+M. The
> same click or key turns it off again.
>
> Cards need Anki open on the same computer, with the AnkiConnect add-on.
>
> Mizune is free and open source (MPL-2.0): https://github.com/finchett/Mizune
>
> Mizune isn't affiliated with Netflix, YouTube or Anki.
>
> The screenshots use an illustrated demo scene with sample subtitles. Artwork: 彩 雅介 / Kimagure After.

See [the other localised listings](translations.md) for the remaining languages.

## Spanish listing for both stores

**Resumen**

> Consulta palabras en subtítulos japoneses de Netflix y YouTube y crea tarjetas de Anki, con la aplicación Mizune o sin ella.

**Descripción**

> Mizune te ayuda a aprender japonés con los vídeos que ves. En Netflix y YouTube, haz clic
> en una palabra de los subtítulos en japonés para consultar su significado. Pulsa una tecla
> para crear una tarjeta de Anki con la palabra, su definición, la frase, el audio y una
> imagen fija o animada de la escena.
>
> Puedes volver a la frase anterior, repetir la actual o hacer una pausa al final de cada
> frase con el teclado. Si el vídeo tiene subtítulos en tu idioma, mantén pulsada una tecla
> para ver la traducción. También puedes copiar cada frase al portapapeles automáticamente.
>
> La extensión funciona por sí sola. Descarga JMdict en español o importa un diccionario de
> Yomitan. Puedes añadir un diccionario en inglés para consultar las palabras que falten.
> Si tienes instalada la aplicación Mizune en el mismo equipo, también puedes usar sus
> diccionarios, sus ajustes de Anki y sus atajos de teclado.
>
> Para activar o desactivar Mizune en una pestaña, pulsa el botón de la barra de herramientas
> o usa Alt+Mayús+M. Para crear tarjetas, abre Anki en el mismo equipo con el complemento
> AnkiConnect instalado. Puedes elegir el mazo, el tipo de nota y el contenido de cada campo.
>
> Mizune es software libre (MPL-2.0). Consulta el código en https://github.com/finchett/Mizune.
> Mizune no tiene relación con Netflix, YouTube ni Anki.
>
> Las capturas muestran una escena ilustrada con subtítulos de ejemplo. La ilustración es de
> 彩 雅介 / Kimagure After.

## Chrome Web Store: Privacy practices

**Single purpose:**

> Mizune helps people learn Japanese from video: it shows a video's Japanese subtitles as
> text, looks words up in a dictionary, and adds them to the user's own Anki as flashcards.

**Permission justifications:**

| Permission | Justification |
|---|---|
| `nativeMessaging` | Talks to the Mizune desktop app (`app.mizune.host`) when the user has it installed, so lookups and cards use the app's dictionaries and settings. Without the app the extension uses its own built-in engine. |
| `activeTab` | Mizune only runs in a tab after the user clicks the toolbar button there (or presses its shortcut). On a page that isn't Netflix or YouTube, the click is what lets it run on that tab. It's also what lets it take the picture of the tab for a flashcard. |
| `scripting` | Checks the current tab for a video and adds Mizune's subtitle overlay to it after the user clicks the toolbar button. |
| `storage` | Keeps the user's settings (Anki deck and note type, keys, theme, subtitle size). |
| `unlimitedStorage` | Dictionaries are stored in the browser, in a SQLite database. With the ones users add they run to hundreds of megabytes, and this keeps the browser from clearing them when space is short. |
| `clipboardWrite` | An option, off by default, copies each subtitle line to the clipboard as it starts, for other language tools that read the clipboard. |
| `tabCapture` | Records the tab's audio for the length of one subtitle line, so the flashcard has the line's audio. It starts when the user adds a card and stops at the end of the line. |
| `offscreen` | A service worker can't record audio or run the dictionary's database, so an offscreen document does both. |
| Host: `netflix.com`, `nflxvideo.net`, `youtube.com` | Reads the subtitle tracks these sites' players load, and draws Mizune's subtitles and lookups over the video. `nflxvideo.net` is where Netflix serves its subtitle files from. |
| Host: `127.0.0.1`, `localhost` | Sends flashcards to Anki through the AnkiConnect add-on, which listens on the user's own computer (port 8765 by default). |
| Optional host: `github.com`, `githubusercontent.com` | Asked for only when the user chooses to download a dictionary hosted on GitHub Releases. |

**Remote code:** No, I am not using remote code. All scripts and the SQLite WebAssembly file
are in the package. (`wasm-unsafe-eval` in the content security policy is for that packaged
WebAssembly.)

**Data usage:** No boxes ticked. Subtitles, lookups and pictures of the video never leave the
browser except as cards sent to the user's own Anki. The one thing sent anywhere is the daily
usage count (`src/usage.ts`), as the apps send it: once a day, a random id made for this install,
the browser, the system and the extension's version, to Google Analytics. It's on unless turned
off in the welcome page or the options. None of Chrome's kinds of user data (personal,
health, financial, authentication, communications, location, web history, user activity,
website content) covers it, so no box applies; the privacy policy describes it. Tick all three
certifications.

## Firefox Add-ons

**Data collection:** the manifest's `data_collection_permissions` says it: none required, and
"technical and interaction data" optional, for the daily usage count. Firefox asks for it when
the extension's installed, and it's sent only if granted (`src/usage.ts`).

**Source code:** yes, the add-on is built. Upload the zip `scripts/extension-source.sh`
makes. Build steps are in `extension/BUILD.md`, which is inside it.

**Notes to reviewer:**

> Built from the attached source; steps are in extension/BUILD.md. It needs JDK 17 as well as
> Node, because engine.js includes code compiled from Kotlin (the dictionary and subtitle
> code the extension shares with the Mizune apps).
>
> To test without accounts: open any YouTube video with Japanese captions and click a word in
> the subtitles Mizune draws. Netflix needs a subscription. The Mizune app and Anki are
> optional. Without the app, download a JMdict edition in the welcome page or in Settings
> under Dictionaries. Without Anki, the card button says Anki isn't connected.
>
> page.js runs in the page's own world on Netflix and YouTube to read the subtitle tracks the
> site's player requests. The only requests the extension makes are to those sites for their
> subtitle files, to AnkiConnect on localhost, to GitHub when the user downloads a dictionary,
> and, only once the optional data permission is granted, one usage count a day to Google
> Analytics (src/usage.ts).
>
> Your build will match ours except in background.js, which has the usage count's measurement
> id and API secret in it: they come from the environment (ORG_GRADLE_PROJECT_analyticsMeasurementId
> and ORG_GRADLE_PROJECT_analyticsApiSecret) and are empty without it. Set them to the two
> values in the submitted background.js and every file is the same.

## Pictures

In `images/`, for both stores:

| File | What | Size |
|---|---|---|
| `1-lookup.jpg` | Look up Japanese words in the subtitles | 1280×800 |
| `2-anki.jpg` | Make Anki cards from what you watch | 1280×800 |
| `3-study-panel.jpg` | Read the subtitles beside the video | 1280×800 |
| `tile-440x280.png` | Chrome's small promo tile (optional, but listings without one rank lower) | 440×280 |

Chrome takes up to 5 screenshots, Firefox any number. Chrome's marquee tile (1400×560) is only
needed to be featured, so there isn't one.

They show no real show, film or site logo. Each is the extension's own popup and card, drawn
from its source by mizune.app's demo (Mizune-Website's demo/) in a browser frame at a made-up
address, over the night street with sample subtitles; the card is Mizune's own note type, not
anyone's collection. All three are in the dark theme. A short line above each says what it shows. The night street is by 彩 雅介 / Kimagure After
(gakaisozai.seesaa.net), whose terms allow commercial use and editing.

The description ends with a credit line for it.

## Order of work

The extension comes out with the app, both at the same version (`appVersion`), since the app
is what answers the extension when it's installed.

1. Chrome: add a new item in the developer dashboard and upload the Chrome zip, without
   submitting it. `npm run package` leaves the manifest's `key` out of it, since the store
   refuses a new item with one. Done: the item's ID is `dednplgialnnobndcihfogimkophlogc`.
2. Copy the item's public key (Package, View public key) onto one line as `chrome.key` in
   `manifest.json`, so unpacked builds get the store's ID too, and set `CHROMIUM_ID` in
   `desktop/.../BrowserHost.kt` to the ID. Done.
3. Firefox: the ID is fixed in the manifest (`extension@mizune.app`), so nothing changes.
4. Put https://mizune.app/privacy/ live.
5. Release the app.
6. Fill in both listings from this file, upload the packages (and, for Firefox, the source
   zip from `scripts/extension-source.sh`), and submit.
