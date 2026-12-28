#!/bin/bash
# Copies Homebrew's libmpv and libtesseract (subtitle OCR), and every Homebrew library they load, into $1,
# rewrites their load paths to @loader_path so they find each other there, and ad-hoc signs them (Apple Silicon refuses to
# load unsigned code). The result doesn't need Homebrew at run time.
# LIBMPV picks another libmpv, such as the LGPL one build-libmpv-lgpl-macos.sh makes; LIBMPV_PREFIX is where that one's
# own libraries (its FFmpeg) live, so they're followed and copied too.
set -euo pipefail

out="$1"

# a bundle made already (CI's LGPL libmpv, by this same script): taken as it is
if [ -n "${LIBMPV_BUNDLE:-}" ]; then
    rm -rf "$out"
    mkdir -p "$out"
    libraries=("$LIBMPV_BUNDLE"/*.dylib)
    cp "${libraries[@]}" "$out/"
    cp -R "$LIBMPV_BUNDLE/licences" "$out/"
    echo "took ${#libraries[@]} libraries from $LIBMPV_BUNDLE into $out"
    exit 0
fi

entries=("${LIBMPV:-/opt/homebrew/lib/libmpv.2.dylib}" "${LIBTESSERACT:-/opt/homebrew/lib/libtesseract.5.dylib}")
rm -rf "$out"
mkdir -p "$out/licences"

# Homebrew libraries a library loads: by full path, or by @rpath/ (some formulae, like webp, link that way); and
# LIBMPV_PREFIX's, when given
own="${LIBMPV_PREFIX:+|^$LIBMPV_PREFIX}"
homebrew_deps() { otool -L "$1" | tail -n +2 | awk '{print $1}' | grep -E "^/opt/homebrew|^/usr/local|^@rpath/$own" || true; }

# where a dependency of $1 really is; an @rpath/ one sits next to $1 in Homebrew, or in its lib folder
resolve() {
    local lib="$1" dep="$2"
    case "$dep" in
        @rpath/*)
            local name="${dep#@rpath/}" dir
            dir=$(dirname "$(realpath "$lib")")
            if [ -e "$dir/$name" ]; then echo "$dir/$name"; else echo "$(brew --prefix)/lib/$name"; fi ;;
        *) echo "$dep" ;;
    esac
}

# walk the dependency tree; each library is copied under the name the others reference it by
queue=("${entries[@]}")
done_list=" "
while [ ${#queue[@]} -gt 0 ]; do
    lib="${queue[0]}"
    queue=("${queue[@]:1}")
    name=$(basename "$lib")
    case "$done_list" in *" $name "*) continue ;; esac
    done_list+="$name "
    file=$(realpath "$lib")
    cp "$file" "$out/$name"
    chmod u+w "$out/$name"
    # Take each notice from the same Homebrew installation as the library. Some builds of aom load libvmaf.
    prefix=${file%/lib/*}
    case "$name" in
        libaom.*)  cp "$prefix/LICENSE" "$out/licences/libaom.txt" ;;
        libopus.*) cp "$prefix/COPYING" "$out/licences/libopus.txt" ;;
        libvmaf.*) cp "$prefix/LICENSE" "$out/licences/libvmaf.txt" ;;
    esac
    while read -r dep; do
        [ -n "$dep" ] && queue+=("$(resolve "$lib" "$dep")")
    done < <(homebrew_deps "$lib")
done

libraries=("$out"/*.dylib)
for f in "${libraries[@]}"; do
    install_name_tool -id "@loader_path/$(basename "$f")" "$f" 2>/dev/null
    while read -r dep; do
        [ -n "$dep" ] && install_name_tool -change "$dep" "@loader_path/$(basename "$dep")" "$f" 2>/dev/null
    done < <(homebrew_deps "$f")
    codesign --force --sign - "$f" 2>/dev/null
done

# nothing may still point into Homebrew, or at an @rpath the app doesn't set
leftover=$(for f in "${libraries[@]}"; do otool -L "$f" | tail -n +2 | grep -E "/opt/homebrew|/usr/local|@rpath/$own" | sed "s|^|$(basename "$f"): |" || true; done)
if [ -n "$leftover" ]; then
    echo "error: libraries still reference Homebrew or @rpath:" >&2
    echo "$leftover" >&2
    exit 1
fi
echo "bundled ${#libraries[@]} libraries ($(du -sh "$out" | cut -f1)) into $out"
