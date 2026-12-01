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
> Japanese subtitles as text. Point at a word to see its dictionary entry, and
> press a key to add it to Anki with the line it came from, the line's audio and a picture of
> the scene.
>
> What it does:
>
> • Looks words up in the subtitles, with JMdict built in. Other dictionaries, such as
> Jitendex, can be added from the options.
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
> Turn it on and off for a tab from the toolbar button, or with Alt+Shift+M. On pages other
> than Netflix and YouTube, it only runs when you click the button there.
>
> Cards need Anki open on the same computer, with the AnkiConnect add-on.
>
> Mizune is free and open source (MPL-2.0): https://github.com/finchett/Mizune
>
> Mizune isn't affiliated with Netflix, YouTube or Anki.
>
> The screenshots use an illustrated demo scene with sample subtitles. Artwork: 彩 雅介 / Kimagure After.

## Chrome Web Store: Privacy practices

**Single purpose:**

> Mizune helps people learn Japanese from video: it shows a video's Japanese subtitles as
> text, looks words up in a dictionary, and adds them to the user's own Anki as flashcards.

**Permission justifications:**

| Permission | Justification |
|---|---|
| `nativeMessaging` | Talks to the Mizune desktop app (`app.mizune.host`) when the user has it installed, so lookups and cards use the app's dictionaries and settings. Without the app the extension uses its own built-in engine. |
| `activeTab` | When the user clicks the toolbar button on a page that isn't Netflix or YouTube, Mizune runs on that tab only. It's also what lets it take the picture of the tab for a flashcard. |
| `scripting` | Checks the current tab for a video and adds Mizune's subtitle overlay to it after the user clicks the toolbar button. |
| `storage` | Keeps the user's settings (Anki deck and note type, keys, theme, subtitle size). |
| `unlimitedStorage` | Dictionaries are stored in the browser, in a SQLite database. With the ones users add they run to hundreds of megabytes, and this keeps the browser from clearing them when space is short. |
| `clipboardWrite` | An option, off by default, copies each subtitle line to the clipboard as it starts, for other language tools that read the clipboard. |
| `tabCapture` | Records the tab's audio for the length of one subtitle line, so the flashcard has the line's audio. It starts when the user adds a card and stops at the end of the line. |
| `offscreen` | A service worker can't record audio or run the dictionary's database, so an offscreen document does both. |
| Host: `netflix.com`, `nflxvideo.net`, `youtube.com` | Reads the subtitle tracks these sites' players load, and draws Mizune's subtitles and lookups over the video. `nflxvideo.net` is where Netflix serves its subtitle files from. |
| Host: `127.0.0.1`, `localhost` | Sends flashcards to Anki through the AnkiConnect add-on, which listens on the user's own computer (port 8765 by default). |
| Optional host: `github.com`, `githubusercontent.com` | Asked for only when the user chooses to download an extra dictionary, which are hosted as GitHub release files. |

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
> To test without accounts: open any YouTube video with Japanese captions and point at a word in
> the subtitles Mizune draws. Netflix needs a subscription. The Mizune app and Anki are
> optional; without them the extension uses its own built-in dictionary, and the card button
> says Anki isn't connected.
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
| `1-lookup.jpg` | A word looked up in the subtitles, over the demo scene | 1280×800 |
| `2-anki.png` | Anki settings, with the card preview | 1280×800 |
| `3-dictionaries.png` | Dictionaries | 1280×800 |
| `4-themes.png` | Appearance and themes | 1280×800 |
| `tile-440x280.png` | Chrome's small promo tile (optional, but listings without one rank lower) | 440×280 |

Chrome takes up to 5 screenshots, Firefox any number. Chrome's marquee tile (1400×560) is only
needed to be featured, so there isn't one.

They show no real show, film or site logo. The demo scene is a still with sample subtitles,
played on a local test page; the card preview is a made-up "Sentence card" note type from a
stand-in AnkiConnect, not anyone's collection. The night street is by 彩 雅介 / Kimagure After
(gakaisozai.seesaa.net), whose terms allow commercial use and editing. The options pages
show the version in the corner, too small to read at the stores' size.

The description ends with a credit line for it.

## Order of work

The extension comes out with the app, both at the same version (`appVersion`), since the app
is what answers the extension when it's installed.

1. Chrome: add a new item in the developer dashboard and upload the Chrome zip, without
   submitting it. `npm run package` leaves the manifest's `key` out of it, since the store
   refuses a new item with one. The dashboard shows the item's ID.
2. If that ID isn't `CHROMIUM_ID` in `desktop/.../BrowserHost.kt` (it won't be, unless the
   store kept the key), copy the item's public key (Package, View public key) onto one line
   as `chrome.key` in `manifest.json`, so unpacked builds get the store's ID too, and set
   `CHROMIUM_ID` to it.
3. Firefox: the ID is fixed in the manifest (`extension@mizune.app`), so nothing changes.
4. Put https://mizune.app/privacy/ live.
5. Release the app.
6. Fill in both listings from this file, upload the packages (and, for Firefox, the source
   zip from `scripts/extension-source.sh`), and submit.
