#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
swiftc -module-cache-path build/Modules App/StudyModels.swift Tests/StudyModelsTest.swift -o build/model-test
build/model-test
swiftc -module-cache-path build/Modules App/{StudyModels,Library,Servers}.swift Tests/ServerTest.swift -o build/server-test
build/server-test
swiftc -module-cache-path build/Modules App/CardTransfer.swift Tests/CardTransferTest.swift -o build/card-test
build/card-test
Tests/reader.sh
clang -fobjc-arc -fmodules -fmodules-cache-path=build/Modules -I"$(brew --prefix)/include" \
    Media/Stream.m Tests/Stream.m -framework Foundation -o build/stream-test
python3 Tests/stream.py
