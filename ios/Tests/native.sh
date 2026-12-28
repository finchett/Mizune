#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
./gradlew -Pios :core:linkDebugFrameworkIosSimulatorArm64 :core:linkDebugTestIosSimulatorArm64
SIMCTL_CHILD_MIZUNE_TEST_RESOURCES="$PWD/core/src/commonTest/resources" \
    xcrun simctl spawn "${1:-booted}" "$PWD/core/build/bin/iosSimulatorArm64/debugTest/test.kexe"
mkdir -p ios/build
xcrun --sdk iphonesimulator swiftc -target arm64-apple-ios17.0-simulator \
    -sdk "$(xcrun --sdk iphonesimulator --show-sdk-path)" -F core/build/bin/iosSimulatorArm64/debugFramework \
    -framework MizuneCore -Xlinker -dead_strip ios/App/StudyModels.swift ios/App/Tokenizer.swift ios/Tests/NativeStudy.swift -o ios/build/study-test
printf '1\n00:00:01,000 --> 00:00:02,000\n食べた\n' > ios/build/native.ja.srt
xcrun simctl spawn "${1:-booted}" "$PWD/ios/build/study-test" \
    "$PWD/app/src/main/assets/dictionaries/JMdict_english.zip" "$PWD/ios/build/native.ja.srt"
