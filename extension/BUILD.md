# Building the extension

The extension is TypeScript bundled by esbuild, plus the code it shares with the Mizune apps
(dictionaries, subtitles, Anki cards), which is Kotlin in `core/` compiled to JavaScript.

## What you need

- JDK 17 (on Ubuntu: `sudo apt install openjdk-17-jdk`)
- Node.js 20 or newer, with npm
- `zip`
- An internet connection: Gradle and npm download their dependencies, and Gradle downloads
  its own copy of Node.js for the Kotlin build

Nothing from Android or the desktop app is needed, though their sources are in the same
repository.

## Build

From the root of the source:

```sh
cd extension
npm ci
npm run package
```

This runs `./gradlew :core:jsBrowserProductionLibraryDistribution` (a few minutes the first
time), then esbuild. The results are:

- `extension/dist/chrome/` and `extension/dist/firefox/`, the unpacked extensions
- `extension/dist/mizune-<version>-chrome.zip` and `-firefox.zip`, the store packages

The version is `appVersion` in `gradle.properties`. After building, run `node --test test/*.mjs`
from `extension/` to check the language files, settings and subtitle requests in both packages. The tests simulate the two
players locally and do not contact the streaming services.

The same source always builds the same files, with one exception. `background.js` carries
the measurement id and API secret for the anonymous daily usage count (`src/usage.ts`). They
come from the environment variables `ORG_GRADLE_PROJECT_analyticsMeasurementId` and
`ORG_GRADLE_PROJECT_analyticsApiSecret`, or from `~/.gradle/gradle.properties`. Without them
they're empty, and nothing is sent. To build exactly the published files, set them to the
two values in the published `background.js`.

## What ends up in the package

| File | Made from |
|---|---|
| `background.js`, `content.js`, `page.js`, `note.js`, `options.js`, `welcome.js`, `card.js`, `offscreen.js` (Chrome only) | `extension/src/`, bundled by esbuild, not minified |
| `engine.js` | `extension/src/engine.ts`, with `core/` (Kotlin, compiled to JavaScript) and the npm packages `@sqlite.org/sqlite-wasm` and `fflate` |
| `sqlite3.wasm` | copied unchanged from `@sqlite.org/sqlite-wasm` |
| `manifest.json` | `extension/manifest.json`, with its `chrome` or `firefox` part merged in |
| everything else | copied from `extension/public/` |

Exact versions are pinned in `extension/package-lock.json`, `build.gradle.kts` and
`gradle/wrapper/gradle-wrapper.properties`.
