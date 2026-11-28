#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
src=app/src/main/java/app/buddy/assistant
javac --release 8 -encoding UTF-8 -d "$classes" \
  "$src/OfficePreview.java" "$src/DocumentPaneWidth.java" tools/test/DocumentPreviewTest.java
java -cp "$classes" app.buddy.assistant.DocumentPreviewTest
