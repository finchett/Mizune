#!/bin/bash
set -euo pipefail
cd "$SRCROOT/.."
case "$PLATFORM_NAME" in
    iphonesimulator) target=iosSimulatorArm64; suffix=IosSimulatorArm64 ;;
    iphoneos) target=iosArm64; suffix=IosArm64 ;;
    *) echo "Unsupported platform $PLATFORM_NAME" >&2; exit 1 ;;
esac
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17)}"
./gradlew -Pios ":core:link${CONFIGURATION}Framework${suffix}"
destination="$BUILT_PRODUCTS_DIR/Study"
mkdir -p "$destination"
ditto "core/build/bin/$target/$(echo "$CONFIGURATION" | tr '[:upper:]' '[:lower:]')Framework/MizuneCore.framework" \
    "$destination/MizuneCore.framework"
