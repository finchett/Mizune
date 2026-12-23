#!/bin/bash
# Use a dedicated booted iPhone simulator with its default Documents library.
set -euo pipefail
cd "$(dirname "$0")/.."
id=${1:?Pass the UUID of a booted test simulator}
if xcrun simctl get_app_container "$id" app.mizune.ios data >/dev/null 2>&1; then
    ./generate.sh
else
    ./build.sh simulator
    xcrun simctl install "$id" build/DerivedData/Build/Products/Debug-iphonesimulator/Mizune.app
fi
name="Mizune Playback Test $(uuidgen).mkv"
documents() { xcrun simctl get_app_container "$id" app.mizune.ios data; }
printf '1\n00:00:00,100 --> 00:00:08,000\nご飯を食べた。\n\n2\n00:00:08,100 --> 00:00:19,000\n明日は何をする？\n' > build/fixture.srt
ffmpeg -hide_banner -loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=24:duration=20 \
    -f lavfi -i anullsrc=r=44100:cl=stereo:d=20 -i build/fixture.srt -map 0 -map 1 -map 2 \
    -c:v mpeg4 -q:v 6 -c:a aac -c:s ass -metadata:s:s:0 language=jpn "build/$name"
cp "build/$name" "$(documents)/Documents/$name"
trap 'data=$(documents) && rm -f "$data/Documents/$name" "build/$name"' EXIT
xcodebuild -project Mizune.xcodeproj -scheme Mizune -configuration Debug -derivedDataPath "$PWD/build/DerivedData" \
    -destination "id=$id" -parallel-testing-enabled NO test
