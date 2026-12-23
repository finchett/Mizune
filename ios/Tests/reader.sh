#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
printf '1\n00:00:01,000 --> 00:00:02,000\n食べた\n' > build/test.srt
for ext in mkv mp4; do
    codec=ass
    if [[ $ext == mp4 ]]; then codec=mov_text; fi
    ffmpeg -loglevel error -y -f lavfi -i color=black:size=128x72:duration=3 -i build/test.srt \
        -c:v mpeg4 -c:s "$codec" -metadata:s:s:0 language=jpn "build/test.$ext"
done
prefix=$(brew --prefix)
clang -fobjc-arc -fmodules -fmodules-cache-path=build/Modules -IMedia -I"$prefix/include" \
    Media/Subtitles.m Tests/Reader.m -framework Foundation -L"$prefix/lib" \
    -lavformat -lavcodec -lavutil -o build/reader
build/reader build/test.mkv build/test.mp4
