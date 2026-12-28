#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export MIZUNE_VERSION=$(sed -n 's/^appVersion=//p' ../gradle.properties)
mkdir -p build
python3 media.py
xcodegen generate
