#!/bin/bash
set -euo pipefail
binary=$1
file "$binary" | grep -q 'dynamically linked shared library' || { echo "Expected a dynamic media framework." >&2; exit 1; }
config=$(strings "$binary" | grep -E -- '-Dgpl=|--enable-avcodec|--enable-gpl|--enable-nonfree|--enable-lib(x26[45]|rubberband)' || true)
if ! grep -q -- '-Dgpl=false' <<< "$config" || ! grep -q -- '--enable-avcodec' <<< "$config"; then
    echo "Could not verify the mpv and FFmpeg configurations." >&2
    exit 1
fi
if grep -Eq -- '-Dgpl=true|--enable-(gpl|nonfree|libx264|libx265|librubberband|postproc)' <<< "$config" ||
   (otool -L "$binary"; nm "$binary") | grep -Ei 'x264_|x265_|libpostproc|rubberband_|libsmbclient' > /dev/null; then
    echo "The media framework contains a disallowed component." >&2
    exit 1
fi
