<div align="center">

<img src="desktop/src/main/resources/icon.png" width="120" alt="">

# Mizune

A video player and browser extension for learning Japanese, with a dictionary in the subtitles.

[![Download](https://img.shields.io/badge/Download-macOS%20·%20Windows%20·%20Linux%20·%20Android-245D4E?style=for-the-badge)](https://github.com/finchett/Mizune/releases/latest)

[![Latest release](https://img.shields.io/github/v/release/finchett/Mizune?label=latest&color=8FCFB4)](https://github.com/finchett/Mizune/releases/latest)
[![Licence: MPL-2.0](https://img.shields.io/badge/licence-MPL--2.0-8FCFB4)](LICENSE)

</div>

![Mizune on Netflix: the subtitles beside the video, 見る looked up and saved, and the card it makes](docs/screenshots/demo.webp)

Mizune puts the Japanese subtitles beside what you're watching, as text you can look up. Click a
word to see what it means, go back a line to hear it again, and save the word to Anki with its
sentence, its audio and a picture.

It's an app for your own videos, on macOS, Windows, Linux and Android, and a
[browser extension](#browser-extension) for Netflix and YouTube. There's a live demo of both on
[mizune.app](https://mizune.app).

## What it does

### Look up words

![The full entry for 疲れる, looked up from 疲れたね, with the conjugation undone](docs/screenshots/full-entry.webp)

Click a word or drag across a phrase. Mizune finds the longest word at that point and undoes the
conjugation, so 食べさせられなかった finds 食べる and shows the steps. Choose a download of JMdict with definitions
in Dutch, English, French, German, Hungarian, Russian, Slovenian, Spanish or Swedish. Coverage
varies by language. You can add English as a fallback, download JPDB frequencies, JMnedict for
names or Jitendex, and import other Yomitan dictionaries.

Simple lookup uses the first dictionary with a meaning for the word. With English definitions
and English subtitles, it can pick a meaning that fits the line. On a computer, turn on Simple lookup
in Settings › Playback. On Android, swipe up in the panel for the full dictionary and swipe down
from the top to return. Choose the panel and fullscreen popup views separately in Settings › Word lookup.

| | |
|---|---|
| ![宿題 looked up with Simple lookup, among the lines around it](docs/screenshots/simple-lookup.webp) | ![無理 looked up from the line over the video](docs/screenshots/over-video.webp) |
| Simple lookup | The line over the video, with the panel put away (**s**) |

### Go line by line

Go back or forward a line, or replay the current one. The video can also pause at the end of
every line. Hold **i**, or hold the line on Android, to see the matching subtitle in one of
21 languages when a translation track is available.

### Make Anki cards

<img src="docs/screenshots/card.webp" width="360" align="right" alt="The Anki card for 見る: the sentence with its furigana, the meaning, the audio and a still">

Press **a**, or tap **Save** or **+** on Android, to add the word with its sentence, the line's audio, a
short clip or a still, the reading as furigana and its pitch accent. The first card makes a deck
and a note type called Mizune in Anki, so there's nothing to set up. Any other note type works
too, with its fields matched by name.

<br clear="right">

### Watch your own videos

![The library: the second episode of ネオンの帰り道, stopped partway, at the top, with two more shows to go on with and the folders below](docs/screenshots/library.webp)

Choose the folder your shows are in. Each folder becomes a series, episodes sort in order, and
Mizune remembers where you stopped and offers the next episode.

Subtitles can be files next to the video or tracks inside it: SRT, ASS and WebVTT, plus picture
subtitles (PGS, VobSub and DVB) inside MKV videos, which are read with OCR (Tesseract on a
computer, Google's ML Kit on Android).

Mizune can also play from a [Jellyfin](https://jellyfin.org/) or
[Plex](https://www.plex.tv/) server, with the same lookups and Anki cards, using the server's
subtitles. Add a server under Settings › General › Media servers (Settings › Media servers on
Android). Its shows are kept in a group of their own unless you mix them in with the ones in your
folder, which you choose from the server's icon at the top left of the library. The icon also
shows when the server can't be reached or has signed Mizune out, and its menu lets you try again
or sign in.

### And the rest

- **Themes.** Jade, Sakura, Nord, Paper, Adwaita, Breeze and OLED Black, in light and dark,
  following the system or not.
- **Anime4K.** Upscaling built into the desktop app.
- **Updates.** New versions download in the background and are checked against a signature
  before they install.

The website, apps and browser extension support 21 interface languages. Each uses the first
supported language in your browser or device preferences. Choose a different language on the
website, on the welcome screen or in Settings. The installer doesn't receive your website
preference. You can choose another language for peeking, turn peeking off and set the order
of your dictionaries separately.

Download dictionaries and desktop picture subtitle languages before watching offline. You can
do this during setup or in Settings. If a video needs a language you haven't downloaded yet,
the desktop app offers to download it when you open the video.

## Browser extension

Mizune for Chrome and Firefox shows the Japanese subtitles on Netflix and YouTube as text, with
the same lookups, line-by-line keys and Anki cards as the app. It's on the
[Chrome Web Store](https://chromewebstore.google.com/detail/dednplgialnnobndcihfogimkophlogc)
and [Firefox Add-ons](https://addons.mozilla.org/firefox/addon/mizune/). Edge, Brave and Arc take
the Chrome one; Zen and LibreWolf, the Firefox one (Firefox 128 or newer).

Its toolbar button, or **Alt+Shift+M**, turns it on in the tab you're watching in. Cards go to
Anki through the [AnkiConnect](https://ankiweb.net/shared/info/2055492159) add-on, so Anki has to
be open. With the app installed on the same computer, the extension uses the app's dictionaries,
Anki settings and keys instead of keeping its own. More on
[mizune.app/browser-extension](https://mizune.app/browser-extension/).

## Install

Download from the [latest release](https://github.com/finchett/Mizune/releases/latest).

- **macOS** (Apple Silicon, macOS 15.8.1 or newer): open the `.dmg` and drag Mizune to
  Applications.
- **Windows** (x64, Windows 10 or newer): run the `.msi`. It installs for your user only, so it
  doesn't need an administrator. It isn't signed yet, so if SmartScreen stops it, choose
  **More info**, then **Run anyway**.
- **Linux** (x64): the `.AppImage` runs on distributions from about 2022 on (Ubuntu 22.04,
  Debian 12, Fedora 36). Make it executable and run it. Ubuntu 24.04, Debian 13 and newer can
  use the `.deb` instead, which uses the system's libmpv:
  `sudo apt install ./Mizune-*-linux-x64.deb`.
- **Android** (arm64, Android 11 or newer): install the `.apk`.
- **Browser extension**: from the
  [Chrome Web Store](https://chromewebstore.google.com/detail/dednplgialnnobndcihfogimkophlogc)
  or [Firefox Add-ons](https://addons.mozilla.org/firefox/addon/mizune/).

macOS and Android install updates themselves. Windows and Linux say when there's a new version
and link to it.

Found a bug, or want something changed? [Open an issue](https://github.com/finchett/Mizune/issues).

## Privacy

Once a day the app sends Google Analytics a random ID made for your install, your platform and
its version, and the app's version. Nothing about what you watch, look up or add to Anki, and
no account. It uses the Measurement Protocol, not Google's SDK, and on desktop it only starts
after setup. Turn it off during setup or under Settings › General › Privacy (Settings › Privacy
on Android). The code is in [`UsageStats`](core/src/jvmMain/kotlin/app/mizune/stats/UsageStats.kt).

The browser extension sends the same once a day, with your browser in place of the platform.
In Firefox it only does once you've allowed it; in Chrome it's on unless you turn it off in the
extension's settings. The code is in [`usage.ts`](extension/src/usage.ts).

If you add a media server, Mizune tells that server what you play from it and how far you've got,
which keeps your progress in step with your other apps. The server also sees your computer's name
in its list of devices. Signing in to Plex goes through plex.tv in your browser. Mizune doesn't
store your password. It keeps the sign-in in the macOS Keychain, the Windows Credential Manager or
the Secret Service on Linux, or, on a Linux system without a keyring, in a file only your user can
read.

## Keys (desktop)

These are the defaults. Every key can be changed under Settings › Keyboard, and the key map
exported as a file to keep or share, or imported from one.

| Key | Does |
|---|---|
| Space | play / pause |
| ↑ / ↓ | previous / next line, stopping at its end if stopping at every line is on |
| h / l | previous / next line, and keep playing |
| j / k | previous / next line, and stop at its end |
| ; | replay this line and stop at its end |
| , / . or ← / → | look up the previous / next word, even across line breaks |
| hold i or /, or hold the line | show the line in the peek language |
| y / o | 5 s back / forward |
| n / m | subtitles 0.1 s earlier / later |
| ' or u | stop at the end of every line, on or off |
| s | hide or show the panel; when it's hidden, the line goes over the video |
| z, or ⌘ + scroll | fill the area, or fit the whole picture |
| f, F11, or double-click | full screen |
| drag the video | move the window |
| ⌘ (Ctrl) + 1–6 | Anime4K modes A, B, C, A+A, B+B, C+A |
| ⌘ (Ctrl) + 0 | Anime4K off |
| Esc | close a lookup, leave full screen, then back to the library |
| click / drag a word | look it up |
| a | add the looked-up word to Anki |
| Return | at the end of a video, play the next one |

Going back a line from a stop replays that line first. While paused, **l** and **k** start
playing instead of skipping ahead. **h** and **l** also skip the stops that **u** turns on, until
you next press **j**, **k** or **;**.

## Gestures (Android)

The app shows these once, on first run.

| Where | Gesture | Does |
|---|---|---|
| Video | tap | play / pause |
| Video | double-tap the left or right edge | 5 s back / forward; keep tapping to go further |
| Video (panel on screen) | drag sideways | scrub; move up or down while dragging to scrub faster |
| Video | pinch | fill the area, or fit the whole picture |
| Video (paused) | tap or drag the bottom line | seek |
| Video (panel off screen) | swipe sideways | previous / next line |
| Video (panel off screen) | double-tap the middle | stop at the end of every line, on or off |
| Video (panel off screen) | hold | show the line in the peek language |
| Line | tap a word | look it up |
| Line | drag across the text | look up the selection |
| Line | hold | show the line in the peek language |
| Lookup in the panel | swipe up | show the full dictionary |
| Dictionary in the panel | swipe down from the top | return to simple lookup |
| Save or + | tap | make a card, or tap the tick to undo |
| Panel | swipe sideways | previous / next line |
| Panel | tap | play / pause |
| Panel | double-tap | stop at the end of every line, on or off |
| Divider | drag | resize the video and the panel; in landscape, drag it off the edge to watch with the line over the video |
| Shoulder triggers | press | previous / next line on RedMagic phones ([details](docs/how-it-works.md#redmagic-shoulder-triggers)) |

## Limitations

- On Android, picture subtitles can be read in English and Japanese. Other peek languages
  need text subtitles.
- Subtitle files next to a video aren't found when the video is opened from another app.
- Text subtitles inside a video on a Plex server can only be read from MKV and MP4 files.
  Picture subtitles inside a video on either server can only be read from MKV files. An MKV file's
  index has to list the subtitles, which files made by mkvmerge or FFmpeg normally do.
- Picture subtitles in separate files, such as a VobSub `.idx` and `.sub` pair, aren't read.
- Media servers send Mizune the original file without transcoding it, so your connection has to be
  fast enough for that file. Seek bar previews show for them only if the server has made them (Jellyfin's
  trickplay images or Plex's video preview thumbnails).
- Plex asks for Plex Pass or Remote Watch Pass to play from a server away from your network.
- Lookups only undo Japanese conjugation.
- The browser extension reads subtitles itself only on Netflix and YouTube, and is for desktop
  browsers. In Firefox, Netflix cards have no audio, as Firefox can't record protected video.
- Android: arm64 and phone layouts only.
- Desktop: Apple Silicon Macs, and x64 Windows and Linux. OpenGL on Windows and Linux has only
  been tested without a real GPU, where the app uses software rendering, and Anime4K needs
  OpenGL.

## Contributing

Bug reports and ideas are welcome as [issues](https://github.com/finchett/Mizune/issues). Small
fixes can go straight to a pull request; for anything bigger, open an issue first so we can agree
on it. [CONTRIBUTING.md](CONTRIBUTING.md) has the details.

Mizune is written with the help of AI tools. Every change is read line by line and tested by hand
before it's merged. Contributions written with AI tools are welcome too, and are reviewed the same
way as any other.

## Development

Building, testing and releasing are in [docs/development.md](docs/development.md). How the
dictionaries, Anki cards, playback and updates work is in
[docs/how-it-works.md](docs/how-it-works.md).

## Licence

Mizune's code is under the [Mozilla Public License 2.0](LICENSE). You can use, change, sell and
redistribute it, and combine it with code under other licences. Changed files have to stay under
MPL-2.0 with their source available. Releases up to 0.4 were GPL-3.0-or-later and stay so.

The mpv and FFmpeg in every build are LGPL builds without their GPL parts. The
libraries, dictionaries, language models and shaders, and their licences, are listed in
[THIRD-PARTY.md](THIRD-PARTY.md).

The demo at the top is the browser extension on Netflix, with a few seconds of
*Frieren: Beyond Journey's End* (© Kanehito Yamada, Tsukasa Abe / Shogakukan / "Frieren"
Project). The desktop screenshots are of made-up shows over still backgrounds: the
[night street](https://gakaisozai.seesaa.net/article/201008article_1.html) and the
[evening road](https://gakaisozai.seesaa.net/article/201101article_1.html) by 彩 雅介 /
Kimagure After, whose [terms](https://gakaisozai.seesaa.net/article/202102article_1.html) allow
this, and the corridor and the office from [Urban Backgrounds](https://wrothsloth.itch.io/urbanbgs) by
wrothsloth (CC BY 4.0). The dictionary entries in them are from JMdict, with
[JPDB](https://jpdb.io/) frequencies.
