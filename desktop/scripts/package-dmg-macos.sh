#!/bin/bash
# package-dmg-macos.sh <app> <version> <out.dmg>
# Sets the app's version and builds a drag-to-Applications disk image.
#
# With MAC_SIGN_IDENTITY (a "Developer ID Application" certificate in the keychain) and
# MAC_NOTARY_PROFILE (a profile saved with `xcrun notarytool store-credentials`), the app and the
# image are signed with that certificate, sent to Apple to be notarised, and stapled, so macOS opens
# them with no warning. Without them the app is signed ad hoc, which macOS opens only after
# right-click › Open.
set -euo pipefail
app="$1"; version="$2"; out="$3"
identity="${MAC_SIGN_IDENTITY:-}"
profile="${MAC_NOTARY_PROFILE:-}"
entitlements="$(cd "$(dirname "$0")/.." && pwd)/macos/entitlements.plist"
staging="$(dirname "$out")/staging"
rm -rf "$staging" "$out"
mkdir -p "$staging"
cp -R "$app" "$staging/"
bundle="$staging/$(basename "$app")"
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $version" -c "Set :CFBundleVersion $version" "$bundle/Contents/Info.plist"

sign() { codesign --force --timestamp --options runtime --sign "$identity" "$@"; }

# notarise <file>: sends it to Apple and waits for the verdict; on a refusal, prints Apple's log
notarise() {
    local result id status
    echo "Notarising $(basename "$1")…"
    result="$(xcrun notarytool submit "$1" --keychain-profile "$profile" --wait --output-format json)"
    id="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])' <<< "$result")"
    status="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["status"])' <<< "$result")"
    if [ "$status" != "Accepted" ]; then
        echo "error: Apple didn't notarise $(basename "$1") ($status):" >&2
        xcrun notarytool log "$id" --keychain-profile "$profile" >&2 || true
        exit 1
    fi
}

if [ -z "$identity" ]; then
    codesign --force --deep --sign - "$bundle"
else
    [ -n "$profile" ] || { echo "error: MAC_SIGN_IDENTITY needs MAC_NOTARY_PROFILE too" >&2; exit 1; }
    work="$(mktemp -d)"
    trap 'rm -rf "$work"' EXIT

    # The libraries inside the jars (JNA, sqlite-jdbc, Skiko), which they unpack and load at run
    # time: Apple looks inside jars too, and the hardened runtime loads only our own signed code.
    for jar in "$bundle"/Contents/app/*.jar; do
        jar="$(realpath "$jar")"
        libs="$(zipinfo -1 "$jar" | grep -E '\.(dylib|jnilib)$' || true)"
        [ -n "$libs" ] || continue
        rm -rf "$work/jar" && mkdir "$work/jar"
        # (names in these jars have no spaces)
        # shellcheck disable=SC2086
        unzip -q "$jar" $libs -d "$work/jar"
        while read -r lib; do sign "$work/jar/$lib"; done <<< "$libs"
        # shellcheck disable=SC2086
        (cd "$work/jar" && zip -q "$jar" $libs)
    done

    # every other piece of code, inside out: the bundled libraries, the Java runtime's, then the
    # runtime itself and last the app, the only one with entitlements
    find "$bundle/Contents" -type f ! -path "$bundle/Contents/MacOS/*" -print0 |
        while IFS= read -r -d '' f; do
            if file -b "$f" | grep -q '^Mach-O'; then sign "$f"; fi
        done
    sign "$bundle/Contents/runtime"
    sign --entitlements "$entitlements" "$bundle"
    codesign --verify --deep --strict "$bundle"

    # the app is notarised and stapled on its own, so a copy taken out of the image (as the
    # updater does) carries its ticket too
    ditto -c -k --keepParent "$bundle" "$work/app.zip"
    notarise "$work/app.zip"
    xcrun stapler staple -q "$bundle"
fi

ln -s /Applications "$staging/Applications"
hdiutil create -volname "Mizune" -srcfolder "$staging" -ov -format UDZO "$out" >/dev/null
rm -rf "$staging"

if [ -n "$identity" ]; then
    codesign --force --timestamp --sign "$identity" "$out"
    notarise "$out"
    xcrun stapler staple -q "$out"
    spctl --assess --type open --context context:primary-signature "$out"
fi
echo "$out ($(du -h "$out" | cut -f1))"
