#!/bin/bash
# Build for a connected device's architecture without selecting a signing team.
set -euo pipefail
cd "$(dirname "$0")"
case ${1:-device} in
    device) destination="generic/platform=iOS"; platform=iphoneos ;;
    simulator) destination="generic/platform=iOS Simulator"; platform=iphonesimulator ;;
    *) echo "Usage: ios/build.sh [device|simulator] [Debug|Release]" >&2; exit 2 ;;
esac
configuration=${2:-Debug}
case "$configuration" in
    Debug|Release) ;;
    *) echo "Choose Debug or Release." >&2; exit 2 ;;
esac
./generate.sh
xcodebuild -project Mizune.xcodeproj -scheme Mizune -configuration "$configuration" \
    -derivedDataPath "$PWD/build/DerivedData" -destination "$destination" CODE_SIGNING_ALLOWED=NO build
app="build/DerivedData/Build/Products/$configuration-$platform/Mizune.app"
test -s "$app/JMdict_english.zip"
test -s "$app/Frameworks/MizuneMedia.framework/MizuneMedia"
otool -L "$app/Mizune" | grep -F '@rpath/MizuneMedia.framework/MizuneMedia'
echo "$PWD/$app"
