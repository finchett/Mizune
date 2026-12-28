#!/bin/bash
# build-libmpv-lgpl-macos.sh <prefix> [--local]
#
# Builds FFmpeg and libmpv without their GPL parts into <prefix>, for the Mac app to bundle in place
# of Homebrew's GPL build (bundle-libmpv-macos.sh, with LIBMPV and LIBMPV_PREFIX). The libraries
# they use come from Homebrew, all LGPL or more permissive: aom, dav1d, libass and what it uses,
# libplacebo, Little CMS, Opus, uchardet, zimg. FFmpeg's configure refuses GPL code unless asked for
# it, and mpv's -Dgpl=false leaves out its own GPL parts. Apple Silicon; about ten minutes.
set -euo pipefail

FFMPEG=7.1.1
MPV=0.41.0

prefix="$(mkdir -p "$1" && cd "$1" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
jobs="$(sysctl -n hw.ncpu)"

# The local build supplies its own macOS 15 dependencies, even on a newer host.
if [ "${2:-}" != --local ]; then
    brew install --quiet meson ninja nasm pkgconf aom dav1d libass libplacebo little-cms2 opus uchardet zimg
fi

cd "$work"
# ffmpeg.org, retried, and FFmpeg's own GitHub mirror if it stays out of reach
mkdir "ffmpeg-$FFMPEG"
curl -sSfL --retry 5 --retry-delay 10 --retry-all-errors "https://ffmpeg.org/releases/ffmpeg-$FFMPEG.tar.xz" -o ffmpeg.tar.xz \
    && tar xJf ffmpeg.tar.xz --strip-components=1 -C "ffmpeg-$FFMPEG" \
    || curl -sSfL --retry 5 --retry-delay 10 --retry-all-errors "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n$FFMPEG.tar.gz" \
        | tar xz --strip-components=1 -C "ffmpeg-$FFMPEG"
cd "ffmpeg-$FFMPEG"
# libopus and libaom encode the audio and pictures of Anki cards (VideoClips.kt). SDL2 is off because
# configure takes it whenever it's installed, and Homebrew's aborts once bundled, without its SDL3
./configure --prefix="$prefix" --enable-shared --disable-static \
    --disable-programs --disable-doc --disable-debug \
    --enable-videotoolbox --enable-audiotoolbox --enable-libdav1d \
    --enable-libopus --enable-libaom --disable-sdl2
# configure records whether GPL code is in; it mustn't be
for option in GPL NONFREE LIBX264 LIBX265 POSTPROC LIBRUBBERBAND; do
    grep -qx "#define CONFIG_$option 0" config.h || { echo "error: check FFmpeg's $option setting" >&2; exit 1; }
done
make -j"$jobs"
make install

cd "$work"
curl -sSfL --retry 5 --retry-delay 10 --retry-all-errors "https://github.com/mpv-player/mpv/archive/refs/tags/v$MPV.tar.gz" | tar xz
cd "mpv-$MPV"
# libmpv only: no player, manual or scripting. Swift stays (as Homebrew builds it): mpv's Mac
# clipboard code needs it
PKG_CONFIG_PATH="$prefix/lib/pkgconfig${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}" \
    meson setup build --prefix="$prefix" --libdir=lib --buildtype=release \
    -Dgpl=false -Dlibmpv=true -Dcplayer=false \
    -Dmanpage-build=disabled -Dhtml-build=disabled -Dpdf-build=disabled \
    -Dlua=disabled -Djavascript=disabled
meson install -C build

echo "built $(ls "$prefix/lib/libmpv"*.dylib | head -1) without GPL code"
