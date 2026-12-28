#!/bin/bash
# The Mac making a release can be newer than the oldest Mac we support. Fetch Homebrew's
# Apple Silicon bottles for macOS 15 into a private prefix, without installing them.
set -euo pipefail
prefix="${1:?usage: sequoia-libs.sh <prefix>}"
export HOMEBREW_NO_AUTO_UPDATE=1
# freetype's pkg-config file requires brotli even on hosts where brew deps omits it.
libs=(aom dav1d libass libplacebo little-cms2 opus uchardet zimg leptonica brotli)
brew deps --union --formula "${libs[@]}" > "$prefix/deps"
while read -r dep; do libs+=("$dep"); done < "$prefix/deps"
brew fetch --retry --os=sequoia --arch=arm "${libs[@]}"
brew --cache --os=sequoia --arch=arm "${libs[@]}" > "$prefix/archives"
mkdir -p "$prefix/Cellar" "$prefix/opt"
while IFS= read -r archive; do
    tar xzf "$archive" -C "$prefix/Cellar"
done < "$prefix/archives"
for dir in "$prefix"/Cellar/*/*; do
    ln -s "$dir" "$prefix/opt/$(basename "$(dirname "$dir")")"
done

# Resolve the two placeholders Homebrew normally fills in at installation. Changing
# a library's load paths invalidates its signature, so sign it again before linking.
find "$prefix/Cellar" -name '*.pc' -exec sed -i '' \
    -e "s|@@HOMEBREW_CELLAR@@|$prefix/Cellar|g" -e "s|@@HOMEBREW_PREFIX@@|$prefix|g" {} +
find "$prefix/Cellar" -type f -name '*.dylib' | while IFS= read -r lib; do
    changes=()
    while read -r path; do
        resolved=${path/@@HOMEBREW_PREFIX@@/$prefix}
        resolved=${resolved/@@HOMEBREW_CELLAR@@/$prefix/Cellar}
        if [ "$path" != "$resolved" ]; then
            if [ "$resolved" -ef "$lib" ]; then
                changes+=(-id "$resolved")
            else
                changes+=(-change "$path" "$resolved")
            fi
        fi
    done < <(otool -L "$lib" | tail -n +2 | awk '{print $1}')
    if [ ${#changes[@]} -gt 0 ]; then
        chmod u+w "$lib"
        install_name_tool "${changes[@]}" "$lib"
        codesign -f -s - "$lib"
    fi
done
