# Third-party software

Mizune's own code is under the [Mozilla Public License 2.0](LICENSE). The mpv and FFmpeg it
bundles are LGPL builds on every platform (Windows, macOS, Linux and Android), built without
their GPL parts. Everything else it bundles or downloads is listed here.

- **JMdict and JMnedict** (optional downloads) are © Electronic Dictionary Research and
  Development Group, under [CC BY-SA 4.0](https://www.edrdg.org/edrdg/licence.html).
  Mizune downloads the [Yomitan editions](https://github.com/yomidevs/jmdict-yomitan).
  Earlier versions included [rikaitan-import](https://github.com/Ajatt-Tools/rikaitan-import)'s
  conversion of the English edition.
- **mpv-android** (`MPVLib.kt`, JNI glue): MIT, © Ilya Zhuravlev and sfan5; see
  `app/src/main/java/is/xyz/mpv/LICENSE`.
- **libmpv and FFmpeg** (Android, fetched by `scripts/fetch-libmpv.sh`): LGPL-2.1+, mpv-android's
  build run in CI without their GPL parts (`scripts/build-libmpv-lgpl-android.sh`: FFmpeg without
  `--enable-gpl`, `--enable-version3` or mbedtls, mpv with `-Dgpl=false`).
- **libmpv and FFmpeg** (macOS): LGPL-2.1+, built in CI or locally without their GPL parts
  (`desktop/scripts/build-libmpv-lgpl-macos.sh`, mpv with `-Dgpl=false`), with
  Homebrew's aom, dav1d, libass, libplacebo, Opus and the libraries they use, under their own LGPL
  or more permissive licences. `release.sh --try` defaults to Homebrew's GPL libmpv.
- **libmpv and FFmpeg** (Windows, from
  [zhongfly/mpv-winbuild](https://github.com/zhongfly/mpv-winbuild)): LGPL-2.1+, built without
  their GPL parts (`-Dgpl=false`, which CI checks).
- **libmpv, FFmpeg and libplacebo** (Linux AppImage): LGPL-2.1+, built in CI without their GPL
  parts (`desktop/scripts/build-libmpv-lgpl-linux.sh`; mpv with `-Dgpl=false`, which CI checks).
  Tesseract and the other libraries they load come from Ubuntu 22.04's packages, gathered by
  [linuxdeploy](https://github.com/linuxdeploy/linuxdeploy), under their own licences. The Linux
  `.deb` uses the system's own libmpv.
- **Anki card media** (macOS and Linux AppImage): FFmpeg uses libaom (BSD-2-Clause) for AVIF
  pictures and libopus (BSD-3-Clause) for audio. Homebrew's libaom also loads libvmaf
  (BSD-2-Clause-Patent). The Mac app includes the notices in `Contents/app/resources/licences`.
  The AppImage includes them in `usr/share/doc/libaom3` and `usr/share/doc/libopus0`.
- **Tesseract on Windows** (from [UB Mannheim's build](https://github.com/UB-Mannheim/tesseract)):
  Apache-2.0, with the libraries it loads: Leptonica (BSD-2-Clause), libarchive (BSD), OpenSSL's
  libcrypto (Apache-2.0), and the zlib, bzip2, xz, zstd, lz4, libjpeg, libpng, libtiff, libwebp,
  giflib, OpenJPEG, JBIG-KIT, LERC, libdeflate, libb2, expat and libiconv libraries under their
  own permissive or LGPL licences, and MinGW's runtime (libgcc, libstdc++, winpthreads).
- **WebView2's loader** (Windows, `WebView2Loader.dll` from Microsoft's
  [WebView2 SDK](https://www.nuget.org/packages/Microsoft.Web.WebView2)): BSD-3-Clause,
  © Microsoft Corporation, with its licence beside it. It draws the Anki pane's card with the
  Edge WebView2 runtime that Windows has; on Linux, the system's WebKitGTK draws it, if it has one.
- **Tesseract** and the picture subtitle models from
  [tessdata_best](https://github.com/tesseract-ocr/tessdata_best) use the Apache-2.0 licence.
  The desktop app downloads models on request. The tests include the Japanese and English models.
- **ML Kit text recognition** (Android, for picture subtitles), with its Japanese model bundled:
  Google's closed-source SDK, under the
  [ML Kit terms](https://developers.google.com/ml-kit/terms).
- The browser extension uses **kuromoji.js** (Apache-2.0) with **doublearray** (MIT).
  The extension includes the licences and the IPADIC dictionary notice in `ipadic/`.
- **Kuromoji** (desktop and Android, Japanese word segmentation) is distributed under Apache-2.0.
  The bundled IPADIC dictionary carries the NAIST and ICOT notices in
  `META-INF/NOTICE.md` inside the Kuromoji IPADIC jar.
- **Compose Multiplatform, JNA, sqlite-jdbc** (desktop): Apache-2.0 / Apache-2.0 or LGPL-2.1 /
  Apache-2.0.
- **Anime4K** shaders (bundled, desktop): MIT, © bloc97; the AutoDownscalePre ones are public
  domain. See `desktop/src/main/resources/anime4k/LICENSE`.
- **Shizuku API** (optional, for the RedMagic shoulder triggers): Apache-2.0.

## Trademarks

The browser extension shows the Netflix and YouTube logos, unaltered, on its
shortcuts to those sites, to say which site each one opens (`extension/public/sites/`). Netflix
is a trademark of Netflix, Inc., and YouTube of Google LLC.
Mizune isn't made, endorsed or sponsored by either of them.
