# How it works

## Dictionaries

- Mizune imports Yomitan and Rikaitan zips: term banks, frequency lists and pitch accent.
  Structured content is rendered as it is, not flattened to text.
- During setup, Mizune suggests a JMdict edition based on the peek language or the interface
  language. Download the dictionaries you want, including JPDB frequency and JMnedict for names.
  In Settings you can also download Jitendex. Dictionaries are stored in SQLite on the device.
- A new translated edition of JMdict goes above English in the dictionary order. English can
  supply definitions for words the translation lacks. Installing Jitendex turns off only the
  English edition of JMdict. You can change the order or turn individual dictionaries off.
- The full entry shows definitions in dictionary order. Simple lookup and Anki use the first
  dictionary with meanings for the word. The meaning matcher uses English subtitles
  with the English edition of JMdict or Jitendex. Other dictionaries keep their own sense order.
  The translation on a card comes from the peek track even if the definition is in a different
  language.
- A lookup starts with the longest dictionary match and undoes conjugations such as
  食べさせられなかった → 食べる. Kuromoji checks ambiguous kana boundaries
  in context so that これがいい splits into これ, が and いい. Dragging across text
  lets you look up a different span.
- Mizune looks up a word on each new line, skipping speaker names and bracketed readings.
  The most common 10,000 words and words without a rank keep the usual text
  colour. Words ranked 10,001 to 30,000 appear in soft blue and rarer words in purple.
  Change rank limits and colours in Settings › Playback on desktop and in the browser extension,
  or Settings › Word highlighting on Android. Select a colour to choose a preset, enter a hex code or restore
  the theme default. If no frequency list is active, Android offers to enable an installed
  list or download JPDB under **Word highlighting**.
- On Android, swipe up on the meaning in the panel for the full dictionary. Swipe down from the top
  of an entry to return to simple lookup. Mizune remembers the panel setting. In Settings › Word lookup,
  choose simple lookup or the full dictionary separately for the panel and the fullscreen popup.
  Tap the icons beside the word to see the frequency rank and matching deck names.
  With Anki enabled, choose **Decks to check** under **Word highlighting**.
- **Highlight words with Anki** is on by default when Anki is enabled. Choose which decks to check
  during setup or in Settings › Playback on desktop and in the browser extension. Mizune includes subdecks and follows
  the deck for new cards until you choose your own list. **Select all decks** selects every deck currently available.
  Changing the list leaves the destination for new cards alone.
- **Mature cards only** is on by default. Mizune dims a word to 60% opacity when a card
  in a selected deck has a review interval of at least 21 days. Turn the setting off to
  dim every word in the selected decks.
- Turn on **Show known word percentage** in Settings › Playback on desktop, or
  Settings › Word highlighting on Android. Mizune scores Japanese
  text subtitles. Scores appear above the progress bar on episode
  artwork and in the subtitle picker. The library uses the selected study track.
  Mizune counts each occurrence of a study word and checks its dictionary form against
  the selected decks. **Mature cards only** applies even when highlighting is off.
  For longer tracks, Mizune first shows a figure from a sample of lines, then updates it
  once it has checked the remaining lines. Mizune keeps completed counts and the last
  successful word list locally. Videos on screen are scored
  first, then the rest of the open folder, each showing an empty badge until its figure is
  ready. Mizune then goes on through the rest of the media folder and the servers while the
  library is open, with a small ring beside the settings button while it works. On Android it
  goes through the servers only on a connection that isn't metered.
  The badge's colour compares the figure with your target, which starts at 90%:
  green within 3 points, blue above that, grey up to 13 points below, and darker grey
  further below. Point at the badge on desktop, or tap it on Android, to see what it counts.
  On desktop, choose **Refresh** beside **Decks to check** to read the list again.
- When a video opens, Mizune reads the field mapped to Word for each note type. For note
  types without a saved mapping, Mizune recognises fields such as Word and Expression.
  It matches dictionary forms, so 食べた counts as 食べる. Adding or removing a card
  refreshes the colours and keeps the current word selected.
- In Simple lookup, the most common words have a filled star with five short rays.
  As words get less frequent, the star loses its rays, then becomes half-filled
  and finally an outline.
  On desktop and in the browser extension, hover over a star to see the frequency rank.
- In Simple lookup, stacked cards mean the word is already in a selected Anki deck, even
  if you haven't studied the word yet. Hover over the cards to see which selected decks
  or subdecks contain the word. **Make Card** creates a card for the current sentence.
  The **Mature cards only** setting affects subtitle colours and automatic selection.
- With both options on, automatic lookup prefers words that are still unknown, then the most
  frequent ranked word. Ties favour words starting with kanji, then the first in the line.
  On desktop, Mizune starts loading deck words in the library and keeps them in memory between videos.
  If Anki is unavailable, Mizune retries in the background and keeps using the last list
  for the selected decks until Anki responds.
- The browser extension checks AnkiConnect when the player opens and while the tab has focus.
  An amber dot on the settings cog means AnkiConnect is unavailable. Open the menu to retry.
  When the desktop app can tell that Anki is closed, the menu offers **Open Anki**.

## Anki cards

Off by default. Turn it on under Settings › Anki or during setup. On Android, tap **Save** or the **+** beside a dictionary entry. On desktop, click the save button or press **a**. Mizune sends the word to Anki with:

- the line, with the word in bold, and the peek-language line as its translation
- the word, its reading as Anki furigana, pitch accent graphs, and a short definition ("first
  day, opening day or premiere"); the full definition is an option
- the line's audio, with 0.3 s either side, as mono Opus (about 4 KB a second)
- the line as an animated AVIF at 360 px, or a still of the frame on screen
- the episode and time

On Android, tap the tick to undo. On desktop, the **−** removes the card. A card whose first field is already in
the deck is refused before anything is cut.

- **Desktop** adds cards through [AnkiConnect](https://ankiweb.net/shared/info/2055492159), so
  Anki has to be open. A separate headless mpv cuts the media from the file, so playback isn't
  interrupted.
- **Android** adds cards straight into AnkiDroid, which doesn't need to be open. The app asks for
  AnkiDroid's permission when cards are turned on. A second, headless libmpv (through JNA, since
  the player's JNI holds the first) decodes the line's frames, and the phone's AV1 encoder makes
  the AVIF: MediaMuxer writes an MP4, which is relabelled as an AVIF sequence. Phones without AV1
  get an animated WebP. Android decodes the line's audio when it can. If Android misses a
  track or can't decode the selected track, the second mpv reads the sound using the player's
  track number. Android encodes the clip as Opus in either case.

Any note type works: pick it, then choose what fills each field. mpvacious's *Japanese
sentences* note type (often kept as *Japanese sentences+*) is filled in field by field. Get it
with its [example deck on AnkiWeb](https://ankiweb.net/shared/info/1557722832) or from
[Ajatt-Tools](https://github.com/Ajatt-Tools/AnkiNoteTypes/tree/main/templates/Japanese%20sentences).
Other note types are matched by their field names.

## Playback

- Android uses libmpv from [mpv-android](https://github.com/mpv-android/mpv-android). A lot of
  what people play is 10-bit H.264, which Android's hardware decoders can't decode and its
  software decoder refuses, so a `MediaCodec` player only shows a black rectangle.
- Desktop uses the same libmpv. mpv's GPU renderer runs in an offscreen OpenGL context (CGL on
  macOS, WGL on Windows, EGL on Linux), and each frame is read back into the Compose window.
  - If OpenGL can't be set up, mpv's software renderer draws into the window instead (about 5 ms
    per 1080p frame on Apple Silicon).
  - OpenGL emulated on the CPU (Mesa's llvmpipe and the like) is slower than mpv's software
    renderer, and drew seams on llvmpipe, so it's skipped.
  - If OpenGL is set up but its frames come back blank, the player switches to software
    mid-playback. It checks the first frames' alpha, since mpv's frames are opaque.
  - `-Prenderer=sw` forces the software renderer.
- [Anime4K](https://github.com/bloc97/Anime4K) v4 shaders are bundled. Choose Off, Auto, Fast or
  Best under Settings › Appearance › Shaders, or from the shader button on the player. They need
  the GPU renderer, so they're unavailable when the app falls back to software.
  - Fast runs Anime4K's smaller networks, and Best its largest (its own HQ setup).
  - Auto goes by the GPU's name as its OpenGL driver reports it. For NVIDIA, AMD and Intel it
    follows Anime4K's guidance: Best from about a GTX 1080, RTX 2060, RX 590, Vega 56, RX 5600
    or 6600, or Arc A580, and Fast below that and for integrated graphics. Apple GPUs are judged
    by core count against about 12 TFLOPS, so the larger Max chips (M2 Max 38-core and up) and
    the Ultras get Best. Anything it doesn't recognise gets Fast.
  - The mode follows the video's resolution, as Anime4K suggests: A for 1080p, B for 720p, C for
    480p. Any of its six modes can be picked under Advanced, or with ⌘ + 1–6.
- Library thumbnails come from a second, headless mpv rather than a separate decoder.
- Subtitles are read from the container directly. Matroska is parsed in the app, including
  zlib-compressed tracks, and SRT, ASS, SSA and WebVTT are parsed. MP4, M4V and QuickTime files
  are read too, fragmented or not, for their timed-text (mov_text) tracks; a QuickTime chapter
  track is left out. A subtitle file next to the video takes priority over embedded tracks in
  its language, and the embedded tracks in other languages still load, so English inside the
  video can sit under Japanese from a file. The tracks are cached per file.
- A subtitle file can be chosen for a video whatever its name, from Add subtitles in the
  player's menu (the options on Android). It's copied into Mizune's data folder, kept per video,
  and read before the video's own tracks every time it opens, from a media server too. Choosing
  one studies it, or peeks at it when it's in the peek language.
- From **Add subtitles** in the player, select **Use a source**. Use the dropdown beside the title
  to switch sources or add one. The picker searches the last source you selected, or the first
  saved source if you haven't picked one yet. Optional comma-separated tags help identify sources.
  Edit them in Settings.
  Tags stay on the device and never restrict searches. **Shows and files**
  searches by title (`/api/entries/search?query=…`) and lists files (`/api/entries/{id}/files`)
  using an `Authorization` header. **SubDL API** uses the title, type, season and
  episode when known, plus the selected language when filtering is on. Both modes have an optional
  download address for sites that serve files separately. The video stays on the device.
  For [SubDL](https://subdl.com/api-doc), enter `api.subdl.com` and your API key. Mizune fills
  in the API and download addresses. The key goes to the v1 search endpoint and, in an
  `x-api-key` header, to `https://dl.subdl.com/subtitle/…` for downloads. A custom download
  host gets no key. Keys are stored like media server tokens, separately from the source list.
- If the study track is missing, Mizune tries the configured sources once per video. It uses
  the folder or media server title and tries files for the episode whose timing fits the video.
  In the player you can search for another title and choose a file for either track. When the
  study track is present and the translation is missing, the picker opens on Translation.
  For English subtitles, set English as the peek language and choose **Translation · English**.
  **Filter by language** starts on and follows the selected tab. Turn it off to search all
  languages and see unlabeled files, with the preferred language first. Mizune remembers the selected show for the next episode.
- For a season pack, Mizune uses the source’s episode information or checks the filenames
  inside the ZIP. If an episode search returns nothing, it tries the whole season automatically.
  Results identify season packs and episode numbers when known. **Choose a file** accepts local ZIPs.
  When several files match, or the episode is unclear, the picker lets you choose. Only the
  selected subtitle is saved with the current video.
- To adjust a translation, open **Timing** and select **Sync to study**. Mizune compares the
  translation’s original timestamps with the study track as it currently plays, including any
  timing corrections. It compares cue starts and ends to handle merged or split lines and
  changes in delay across breaks. It leaves the study track and shared offset alone. A new translation
  uses the same method automatically when the study track is available. No audio is needed.
- For other newly chosen files, Mizune uses the timing of a track that came with the video,
  preferring a full dialogue track. Without one, it detects speech in the video’s audio and
  caches the result. To line up the study track with the audio directly, use **Line up**.
  A hidden mpv decodes the audio on desktop and Android’s own decoder does it on the phone.
- `SubtitleSync` compares the two timelines at 100 samples per second. It uses FFT
  cross-correlation to try shifts of up to ten minutes and common frame rate changes, then
  checks for sections that need a different shift. An unclear match leaves the file as it
  came. `TrackTimings` saves the correction separately for each video and track so **Undo**
  restores the original timestamps. The timing preview shows the original cues as dashed
  lines and the adjusted cues as solid lines. Drag the strip to nudge the shared offset.
- Subtitle files don't have to be UTF-8. A byte-order mark, UTF-16 or an old code page (Arabic
  windows-1256, Shift_JIS, GBK, Big5, windows-1251 and others) is recognised. The file's language
  tag and the languages in settings narrow the guess, and the reading that gives that script's
  commonest letters wins.
- Picture subtitles (Blu-ray PGS, DVD VobSub and broadcast DVB) inside an MKV file are decoded
  in the app and read with
  [Tesseract](https://github.com/tesseract-ocr/tesseract) on the desktop. Download the
  models for Japanese and any of the 21 translation languages you need in setup, in Settings
  or when opening a video. Mizune
  checks each file against the size and checksum of a specific version before installing
  the model in its data folder. Previously cached Japanese and English models move there
  on upgrade. Clearing the cache leaves installed models in place. Remove them in Settings.
  Android uses Google's [ML Kit](https://developers.google.com/ml-kit/vision/text-recognition/v2).
  Its bundled Japanese model reads English too. Both apps look for pictures in the study and
  peek languages and restore picture tracks previously chosen for the video. Text tracks
  take priority in each language. Picture timings come from the file, so they can be used a second
  after the video opens. Each line's text is read a few lines ahead of playback and, for a file
  on this computer or phone, the rest in the background, at about 50 ms a line on an M-series Mac
  and 20–50 ms on a recent Android phone. The text is kept, so a second viewing needs no OCR.
  - The DVB decoder follows ETSI EN 300 743. It reads bitmap objects, not the character-coded or
    progressively coded kinds.
  - A VobSub track's colours come from the palette in the track's header. VobSub kept as separate
    `.idx` and `.sub` files isn't read.
- Tracks, audio included, are picked by the languages in settings. A track chosen for one video
  (the cog in the player) overrides that for that video. A track's language tag is checked
  against its text: each line counts towards a language by its script, so a Japanese track
  tagged `eng` is still found, an English track with Japanese song lyrics stays English, and a
  track tagged `und` is judged by its text alone.

## Media servers

Both apps play from Jellyfin (10.10 or later) and Plex. The clients are in `core`'s
`servers` package, behind the `MediaServer` interface: checking the connection, listing libraries
and their contents, asking how to play a video, fetching subtitle text and artwork, reporting
progress and marking videos watched. `JellyfinServer` and `PlexServer` implement it.
`JellyfinSignIn` signs in with a password or Quick Connect, and `JellyfinDiscovery` finds servers
on the local network. `PlexSignIn` has the user approve a PIN on plex.tv in the browser, then keeps
the token of the server they choose along with its local, remote and relayed addresses. The calls
for Plex progress and watched state follow python-plexapi.

A local address can belong to a different machine on another network, so both clients send the
token only to an address that has named the account's server, asked without the token: Jellyfin's
`/System/Info/Public` or Plex's `/identity`.

### Playback

mpv and the card cutter never connect to a media server themselves. `StreamProxy`, a small HTTP
server that listens only on 127.0.0.1, fetches the file for them and adds the authentication
headers. This way neither needs TLS support of its own, so the LGPL builds of mpv and FFmpeg stay
as they are, and the token stays out of mpv and its logs. Each registered video has a random
128-bit path, which another program can't guess, and the proxy only sends the headers to the
server's own origin if it's redirected. Certificates are checked by Java, so a certificate it
doesn't trust is refused.

`ServerStream` opens a server video. It asks the server for the playback info, registers the file's
address with the proxy, requests the first byte so that a refusal can be shown in the server's
words, and only then gives the local address to mpv. The server always sends the original file.

Mizune fetches text subtitle tracks from the server and caches the parsed tracks by the video's
key and the file's version. A set isn't cached if it's empty or a track failed to load. Jellyfin
can give the text of tracks inside a video as well as separate files. Plex only serves separate
files, so Mizune reads the tracks inside an MKV or MP4 video from the file itself.

### Seek bar previews

The pictures over the seek bar of a server video are the server's own, so the video isn't read for
them. Nothing is fetched until the seek bar is pointed at, and a server that hasn't made any
pictures leaves only the time there.

- **Jellyfin** makes "trickplay" sheets, each a grid of thumbnails taken at a fixed
  interval. The item's `Trickplay` field says which widths there are; Mizune takes the one nearest
  the preview's and fetches `/Videos/{item}/Trickplay/{width}/{sheet}.jpg`.
- **Plex** makes them when **Generate video preview thumbnails** is on, and the video's part then
  says `indexes="sd"`. Mizune fetches `/library/parts/{part}/indexes/sd`, a BIF file with all the
  pictures, if it's no more than 16 MB. A larger one, or one it can't read, is left and each picture
  is asked for by its time (`/indexes/sd/{milliseconds}`). These calls follow Plex's API reference.

A sheet or picture over 8 MB is left unread. What's fetched is kept in memory until the video is
closed, and isn't written to disk.

### Reading tracks inside a video

`MatroskaSubtitleExtractor.extractCued` reads an MKV file over HTTP range requests, using the
file's index (the Cues, usually at the end), which lists where each subtitle block is. It fetches
the start of the file for the list of tracks, then the index, then the blocks. A track is matched with
the server's by its position in the file, and its codec and language have to agree. For a
24-minute episode with two text tracks this is well under 100 KB.

Plex doesn't serve the text tracks inside a video, so they're always read this way. Jellyfin does,
but it has to read the whole file to extract them, so Mizune reads them from an MKV file itself and
asks Jellyfin only for the tracks it couldn't read.

`Mp4SubtitleExtractor` reads an MP4, M4V or QuickTime file the same way, for Plex. It finds the
movie header from the sizes of the boxes before it, wherever in the file the header is, and then
fetches the lines that the header's sample tables point to. A track is matched by its position,
codec and language too. A fragmented MP4 keeps its tables in pieces throughout the file, so it
takes a request for each fragment.

`HttpRangeSource` makes the requests. Parts that are close together are asked for at once, four
requests run at a time, and it stops after 64 MB or 50,000 requests. An answer that isn't the part
asked for is hung up on without being read, so a server that ignores ranges never sends Mizune the
whole video. A track that the index doesn't list is left unread, because finding its blocks would
mean reading the whole file.

Picture tracks are read the same way, for both Plex and Jellyfin. The timing of a PGS or DVB
track needs only the first 2 KB of each block, and a VobSub track's needs only each block's time
and duration. A line's picture is fetched when the line is about to be shown, so unlike a
local file's, the rest of the track isn't read in the background, and lines not yet reached are
blank in the transcript. The timing and the text already read are kept, so those lines need
nothing from the server next time.

The known-word percentage counts a server video's text tracks, including ones read this way. As
with local files, picture subtitles aren't counted.

The server is told when playback starts, about every ten seconds while playing, after a pause or a
seek, and when it stops. A video watched to the end is marked watched. A quick look reports the
position it started from when it stops. Reports are sent one at a time in the background. A failed
one is logged and not sent again. A video resumes from the later of the position kept on this
device and the server's, so rewinding in another app doesn't move it back here.

### Keys and sign-ins

Per-video state, such as the position and the chosen tracks, is stored under a key made by
`ServerKeys` from the server's own id and the item's id, for example
`jellyfin:<server id>/<item id>`. It survives a change of the server's address and signing in
again.

Accounts are kept in the app's preferences without their tokens. `ServerSecrets` puts the tokens in
the macOS Keychain, the Windows Credential Manager or the Secret Service, and falls back on Linux to
an owner-only file in the data folder. On Android, `EncryptedSecrets` keeps them in the app's
private preferences, encrypted with AES-GCM under a key held in the Android Keystore. That key
never leaves the phone, so after a restore to another phone Mizune asks you to sign in to the
server again. Tests use tokens held in memory and a stand-in keyring, so they don't touch the real
stores unless asked to ([development.md](development.md#tests)).

### The library

A server's shows and films are in a group of their own unless the server is set to be mixed in,
when they're listed with the local folders and videos. A top-level folder of the media folder is
merged with a server's show when their titles are the same after ignoring case, character width,
release tags and a year in brackets at the end. Where both give a year, or an id from TVDB, TMDB or IMDb, these have to agree
as well. A folder gives an id the way Jellyfin or Plex reads one, such as `[tvdbid-12345]` or
`{tvdb-12345}`. Nothing is merged when there's doubt: two shows on a server match the folder, a show
matches two folders, or two servers' matches disagree about the year or an id.

The episodes of a merged show are matched by season and episode number, and the local file is
listed in place of the server's copy, under the server's title for that episode. A show stays as
two cards when its files can't be placed in the server's seasons: most of them have no number;
their names give no season and the server has no first season; or the server has several seasons
and a number runs past the end of its season, as with absolute numbering. To check this Mizune lists a matching show's seasons and their episodes,
so the two cards become one once these have arrived. The same listing gives the merged card its
line of how many videos there are and how many are watched: the folder's own, and the episodes
only the server has.

On the library's top page, a show on a server has that line too, from the episode and watched
counts the server sends with the show (`leafCount` and `viewedLeafCount` from Plex,
`RecursiveItemCount` and `UserData.UnplayedItemCount` from Jellyfin). When the server doesn't
send them the card has no line. When a server has a group of its own, the local folders are headed
"On this Mac", "On this PC" or "On this computer", as the server's group is headed with its name.

This has limits. A show named differently in the two places (in Japanese in one and in romaji in
the other, for example) is listed twice. A file without a number in its name can't be matched, and
films are never matched with local files. Two servers' copies of a show are only combined when
there's a local folder for it. Playing the local file doesn't tell the server anything.

The top of the library is listed again when the window regains focus, a show's or folder's page
when it's opened, and both after something is watched. If a server stops being reachable, the cards
already listed stay in place, faded.

The latest listings are written to the app's cache directory, one JSON file per account in
`servers/`, so that the cards are there at the next start while the server can't be reached. A file
holds what `ServerItem` carries (ids, names, numbers, watched state and where the user stopped), with
no addresses and no tokens. Signing out of an account or removing it deletes its file.

Mizune doesn't transcode or download videos for offline use. Media servers aren't supported on
Android or in the browser extension.

## Updates

Both apps check the latest release's `update.json` at launch and every six hours. When there's
a new version they download it in the background, check it against the feed's signature and
SHA-256, and offer **What's new**.

- **macOS** copies the new app out of the `.dmg` and swaps it in when the app quits, or straight
  away with **Restart now**. This only works where the app can write to its own folder, as in
  /Applications. Anywhere else it links to the release instead.
- **Android** installs through PackageInstaller. The first update asks for "Install unknown
  apps" and a confirmation. After that the app is its own installer, so on Android 12 and newer
  updates go in without asking when you leave the player.

## RedMagic shoulder triggers

On RedMagic phones the two capacitive shoulder triggers can step to the previous and next line.
It's off by default, and needs [Shizuku](https://shizuku.rikka.app/). Turn it on in the advanced
settings.

The triggers report `KEY_F7` and `KEY_F8`, but those events never reach an app. The sensors are
unpowered unless Nubia's game settings are on, and Nubia's game service takes the keys first. So
the app goes around the input stack. While a video is open, a Shizuku user service with shell
privileges turns the sensors on, sets the setting again every second because Nubia resets it,
and reads the device nodes with `getevent`. The settings are put back on exit.

Shizuku has to be started again after every reboot, but the app's permission stays. Nothing else
in the app uses it. The approach comes from [RedTrigger](https://github.com/zampierilucas/RedTrigger).
