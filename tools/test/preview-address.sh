#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 8 -d "$out" app/src/main/java/app/buddy/assistant/PreviewAddress.java tools/test/PreviewAddressTest.java
java -cp "$out" app.buddy.assistant.PreviewAddressTest
