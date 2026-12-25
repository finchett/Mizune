# Development

## Build: desktop

```sh
brew install mpv tesseract                # libmpv and libtesseract, found at run time
./gradlew :desktop:run
./gradlew :desktop:packageMacRelease      # desktop/build/release/*.dmg, libmpv bundled
```

Packaging copies Homebrew's libmpv and libtesseract, and the libraries they load, into the app
and relinks them, so the result doesn't need Homebrew.

Windows and Linux are packaged by the *Desktop builds* workflow on GitHub's runners, because
jpackage only packages for the system it runs on. It makes an `.msi` with shinchiro's libmpv
bundled, and a `.deb` that depends on the system's libmpv. `release.sh` takes them from the run
for the commit it releases.

To try a first launch without touching your own settings, run a packaged build with
`JAVA_TOOL_OPTIONS="-Duser.home=/tmp/fresh -Dmizune.prefs=app/mizune-fresh"`.

## Build: Android

```sh
./scripts/fetch-libmpv.sh          # mpv-android's native libs, built without GPL code (Android libmpv workflow)
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17, Android SDK platform 36, and an arm64 device on Android 11 or newer.

The native libraries aren't committed. `app/src/main/java/is/xyz/mpv/MPVLib.kt` is copied
unchanged from the same mpv-android tag, because the prebuilt `libplayer.so` binds to that exact
class. Update the two together.

## Build iOS

Use an Apple Silicon Mac with Xcode, iOS platform support, JDK 17 and XcodeGen
(`brew install xcodegen`). Open Xcode once to finish installing the development tools.
If the command line tools point to a different installation, set
`DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer` in the build environment.

```sh
ios/build.sh             # unsigned iPhone and iPad build
ios/build.sh simulator   # arm64 simulator build
ios/build.sh device Release  # optimised unsigned build
```

The scripts generate `ios/Mizune.xcodeproj` from `ios/project.yml`. To run on a phone,
run `ios/generate.sh`, open the project, select your development team under Signing &
Capabilities, then choose the phone and run the Mizune scheme. Regenerate the project
after adding source files or changing the app version. Generated project changes are
local and are replaced on regeneration.

The app requires iOS 17 or later. The Xcode build phase runs Gradle with `-Pios` to
build MizuneCore for the selected destination. The SwiftUI player uses a separate
dynamic framework, MizuneMedia, for libmpv and FFmpeg. The build checks the linked
framework for the expected LGPL configuration. On first use, `ios/media.py` downloads
the pinned MPVKit manifest and the iOS dependencies of its LGPL product. It verifies
the manifest and archive checksums and creates a local Swift package in `ios/build`.

`ios/Tests/run.sh` runs the Swift and media reader tests on the Mac with Homebrew
FFmpeg and mpv headers installed. The server and attachment tests use fixtures and
temporary local connections. They do not require Anki or a media server.
With an iPhone simulator running, `ios/Tests/native.sh` runs the shared Kotlin tests
on iOS. It then imports the bundled dictionary and checks lookup, card fields and
Japanese subtitles through the Swift interface.
Pass the simulator UUID as an argument if more than one simulator is running.

For the playback test, use a dedicated, booted iPhone simulator with its default
Documents library. Run `ios/Tests/playback.sh UUID` with that simulator's UUID.
The script installs the app and supplies a short synthetic MKV. The UI tests
open library settings and switch between the Jellyfin and Plex forms without
signing in. During playback they check word lookup, the full dictionary,
subtitle settings and line swipes. In landscape they drag the study panel
away, look up a word over the video and pull the panel back.

## Release

```sh
./scripts/release.sh --try notes.md   # same files in dist/, feed on localhost, to try the update first
./scripts/release.sh notes.md         # builds, signs and drafts the GitHub release
gh release edit v1.0.0 --draft=false  # publishing is what sends the update
```

The version is `appVersion` in `gradle.properties`, and Android's versionCode is derived from
it. The update feed is signed with `~/.keystores/mizune-update.pem`, whose public half is in
`core`'s `Updates`. Release APKs are signed with `~/.keystores/mizune.jks` (`-PmizuneKeystore`
points at `mizune.properties`). Back both up: installed apps accept no other feed key, and
Android won't update an app signed with a different key.

## Tests

```sh
./gradlew :core:allTests   # on the JVM, and in Node.js for what the browser extension shares
MIZUNE_TEST_VIDEO=any.mkv ./gradlew :desktop:test   # drives the real player offscreen
MIZUNE_TEST_PGS=bluray.mkv ./gradlew :desktop:test  # reads a real episode's PGS tracks
```

The Matroska test compares extraction with reference files made by ffmpeg. It skips itself
unless you point it at a real episode:

```sh
MIZUNE_TEST_MKV=episode.mkv \
MIZUNE_TEST_JA_SRT=episode.ja.srt \  # ffmpeg -i episode.mkv -map 0:s:<ja> episode.ja.srt
MIZUNE_TEST_EN_ASS=episode.en.ass \  # ffmpeg -i episode.mkv -map 0:s:<en> -c:s copy episode.en.ass
./gradlew :core:jvmTest
```

The MP4 tests run on small files in `core/src/jvmTest/resources/mp4`. One more compares a real
file's first text track with ffmpeg's reading of it:

```sh
MIZUNE_TEST_MP4=episode.mp4 \
MIZUNE_TEST_MP4_SRT=episode.srt \  # ffmpeg -i episode.mp4 -map 0:s:0 episode.srt
./gradlew :core:jvmTest
```

The media server tests run with the others, against stand-in servers on this computer, so they
need no Jellyfin or Plex server. To run only them:

```sh
./gradlew :core:jvmTest --tests 'app.mizune.servers.*'
./gradlew :desktop:test --tests '*Server*'
```

The stores for media server sign-ins are tried against the system's real keychain or keyring only
when asked, under a throwaway name:

```sh
MIZUNE_TEST_KEYCHAIN=1 ./gradlew :desktop:test --tests '*ServerSecretsTest'
```

The README's screenshots come from `ReadmeScreenshots`, which renders the real screens at twice
the size. Its header says what it needs.

`ServerScreenshots` does the same for the library with a media server, using an in-memory server
and made-up shows. Give it a folder to write to, as a full path:

```sh
MIZUNE_TEST_SERVER_SHOTS="$PWD/shots" ./gradlew :desktop:test --tests '*ServerScreenshots'
```

Run the Android unit tests with `./gradlew :app:test`. For the release variant,
run `./gradlew -PtestBuildType=release :app:test`.

The Android test APK runs the tests from `core/src/commonTest` on the device
alongside the media and subtitle tests in `app/src/androidTest`. For a dedicated
emulator, build and install both debug APKs as described in `LineFramesTest.kt`.
Use `adb shell run-as app.mizune` to put two fixtures in the app's internal
`files` directory. Supply a moving clip with audio at least 304 seconds long as
`test-video.mp4` and the bilingual picture subtitles described in
`MlKitRecognizerTest.kt` as `pgs-test.mkv`. The following command requires both
fixtures and leaves the video library alone.

```sh
adb shell am instrument -w -e syntheticMedia true app.mizune.test/androidx.test.runner.AndroidJUnitRunner
```

## Debugging

Some phones turn off logcat for third-party apps, so crashes go to `files/last_crash.txt` and
lookup failures to `files/errors.log`:

```sh
adb shell run-as app.mizune cat files/last_crash.txt
```

## Layout

```
core/       Kotlin Multiplatform, shared by every platform. commonMain also builds for
            JavaScript, for the browser extension; jvmMain is what only the apps use
  subs/        SRT/ASS parsers, Matroska and MP4 extractors, embedded-track cache, picture-subtitle decoding
               and line-by-line OCR (the engine is each platform's)
  media/       audio tracks as mpv lists them
  dictionary/  Yomitan importer, SQLite store (behind Sql), deinflector, lookup, catalogue
  mining/      card model and store for Anki export
  library/     natural sort, video names
  servers/     Jellyfin and Plex clients, sign-in, and the loopback stream proxy
  update/      the signed update feed
ios/        SwiftUI for iPhone and iPad
  App/         library, playback, settings, subtitle sources and AnkiMobile
  Media/       dynamic framework for playback, extraction and picture subtitles
  Study/       Kotlin entry points shared by the iOS framework and JVM tests
shared-ui/  Compose shared by Android and desktop: dictionary panel, glossary renderer, themes
app/        Android
  player/      MpvView (libmpv surface), PlayerSession (playback state, line stepping)
  subs/        sidecar and embedded subtitle loading via SAF
  dictionary/  AndroidSql, bundled dictionaries
  triggers/    Shizuku user service for the RedMagic shoulder buttons
  ui/          library, player, settings
desktop/    Compose Desktop
  mpv/         libmpv over JNA, rendered offscreen into a Skia bitmap
               library, player, settings, welcome, window chrome for each OS
```
