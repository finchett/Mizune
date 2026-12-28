#!/bin/bash
# Build the LGPL bundle when GitHub couldn't allocate a Mac. Run from the repo root.
set -euo pipefail
dest="${1:?usage: local-libmpv-macos.sh <new bundle directory>}"
[ ! -e "$dest" ] || { echo "$dest already exists." >&2; exit 1; }
[ "$(uname -ms)" = "Darwin arm64" ] || { echo "An Apple Silicon Mac is required." >&2; exit 1; }
for tool in brew meson ninja cmake pkg-config; do
    command -v "$tool" >/dev/null || { echo "Missing $tool. See docs/development.md." >&2; exit 1; }
done

# A short path also leaves room for install_name_tool in the bottles' load commands.
prefix=$(mktemp -d /tmp/mzn.XXXXXX)
trap 'rm -rf "$prefix"' EXIT
out="$prefix/bundle"
desktop/scripts/sequoia-libs.sh "$prefix"
export MACOSX_DEPLOYMENT_TARGET=15.0
unset PKG_CONFIG_PATH HOMEBREW_PREFIX LIBMPV_BUNDLE
export PKG_CONFIG_LIBDIR
PKG_CONFIG_LIBDIR=$(printf '%s:' "$prefix"/opt/*/lib/pkgconfig "$prefix"/opt/*/share/pkgconfig)
# Homebrew describes the system zlib and bzip2 here.
PKG_CONFIG_LIBDIR+="$(brew --repository)/Library/Homebrew/os/mac/pkgconfig/15"
desktop/scripts/build-libmpv-lgpl-macos.sh "$prefix" --local

# Homebrew's Sequoia Tesseract requires 15.8.2. Build the library we use for OCR
# against the same deployment target as mpv, without the training tools.
curl -fsSL --retry 3 https://github.com/tesseract-ocr/tesseract/archive/refs/tags/5.5.6.tar.gz -o "$prefix/ocr.tar.gz"
echo "0344a7f4dee60cb59aa3898537db71e704657e7ed5d1ab3d4abf21f15c8a6cdd  $prefix/ocr.tar.gz" | shasum -a 256 -c -
tar xzf "$prefix/ocr.tar.gz" -C "$prefix"
cmake -S "$prefix/tesseract-5.5.6" -B "$prefix/ocr" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON -DBUILD_TRAINING_TOOLS=OFF \
    -DCMAKE_IGNORE_PREFIX_PATH="/opt/homebrew;/usr/local" -DENABLE_NATIVE=OFF \
    -DDISABLE_ARCHIVE=ON -DDISABLE_CURL=ON -DDISABLE_TIFF=ON
cmake --build "$prefix/ocr" --target libtesseract
cp -L "$prefix/ocr/libtesseract.dylib" "$prefix/lib/libtesseract.5.dylib"
install_name_tool -id "$prefix/lib/libtesseract.5.dylib" "$prefix/lib/libtesseract.5.dylib"

LIBMPV="$prefix/lib/libmpv.2.dylib" LIBMPV_PREFIX="$prefix" LIBTESSERACT="$prefix/lib/libtesseract.5.dylib" \
    desktop/scripts/bundle-libmpv-macos.sh "$out"

# Catch a newer dependency from the build Mac even if playback works here.
otool -l "$out"/*.dylib | awk '
    /\.dylib:$/ { file = $0 }
    $1 == "minos" {
        split($2, v, ".")
        if (v[1] > 15 || (v[1] == 15 && (v[2] > 8 || (v[2] == 8 && v[3] > 1)))) {
            print file, "requires macOS", $2 > "/dev/stderr"
            exit 1
        }
    }'

test -s "$out/libmpv.2.dylib"
test -s "$out/libtesseract.5.dylib"
test -s "$out/licences/libaom.txt"
test -s "$out/licences/libopus.txt"
strings "$out/libmpv.2.dylib" | grep -- '-Dgpl=false' >/dev/null
MIZUNE_TEST_RESOURCES="$(cd "$out" && pwd)" MIZUNE_TEST_MPV=1 MIZUNE_TEST_TESSERACT=1 \
    ./gradlew --configure-on-demand :desktop:test --rerun --tests '*MpvPlaybackTest*' \
    --tests '*VideoClipsTest*' --tests '*VideoSpeechTest*' --tests '*TesseractTest*'
mkdir -p "$(dirname "$dest")"
mv "$out" "$dest"
