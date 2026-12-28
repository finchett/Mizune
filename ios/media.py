"""Prepare only the iOS dependencies of the LGPL MPVKit product.

SwiftPM resolves binary targets from the other products too. Use the pinned
upstream checksums and retain the two C targets and their linker settings.
"""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from pathlib import Path
import re
import subprocess

root = Path(__file__).resolve().parent / "build"
package = root / "MPVKit"
manifest = root / "MPVKit.swift"
version = "1.1.1"
digest = "8742ef2e742a96f8bcc46838e17be81ef709f8cc89381d3d324cbd7bf010d0da"


def download(url, path, checksum):
    if not path.exists() or sha256(path.read_bytes()).hexdigest() != checksum:
        subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location",
                        "--retry", "3", "--proto", "=https", "-o", path, url], check=True)
        if sha256(path.read_bytes()).hexdigest() != checksum:
            raise ValueError(f"Checksum mismatch for {path.name}")


def extract(asset):
    name, url, checksum = asset
    archive = root / (name + ".zip")
    target = package / (name + ".xcframework")
    stamp = package / ("." + name)
    if target.is_dir() and stamp.exists() and stamp.read_text() == checksum:
        return
    download(url, archive, checksum)
    subprocess.run(["unzip", "-oq", archive, "-d", package], check=True)
    if not target.is_dir():
        raise ValueError(f"Missing {target.name}")
    stamp.write_text(checksum)


package.mkdir(parents=True, exist_ok=True)
download(f"https://raw.githubusercontent.com/mpvkit/MPVKit/{version}/Package.swift", manifest, digest)
source = manifest.read_text()
prefix = source[:source.index('        .target(\n            name: "_MPVKit-GPL"')]
prefix = re.sub(r'        \.library\(\s*name: "MPVKit-GPL",.*?\),', '', prefix, flags=re.S)
prefix = re.sub(r' *\.target\(name: "Libluajit".*', '', prefix)  # macOS only
targets = re.findall(r'\.binaryTarget\(\s*name: "([^"]+)",\s*url: "([^"]+)",\s*checksum: "([a-f0-9]+)"\s*\)', source)
assets = [item for item in targets if f'"{item[0]}"' in prefix]
if len(assets) != 28 or "GPL" in prefix or any("GPL" in url for _, url, _ in assets):
    raise ValueError("Unexpected MPVKit dependencies")

with ThreadPoolExecutor(max_workers=6) as pool:
    list(pool.map(extract, assets))
for name in ("_MPVKit", "_FFmpeg"):
    directory = package / "Sources" / name
    (directory / "include").mkdir(parents=True, exist_ok=True)
    for path in (directory / "dummy.c", directory / "include/dummy.h"):
        if not path.exists():
            path.touch()

local = prefix + "".join(f'        .binaryTarget(name: "{name}", path: "{name}.xcframework"),\n'
                         for name, _, _ in assets) + "    ]\n)\n"
output = package / "Package.swift"
if not output.exists() or output.read_text() != local:
    output.write_text(local)
