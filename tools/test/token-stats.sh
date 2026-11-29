#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac --release 8 -encoding UTF-8 -d "$classes" \
  app/src/main/java/app/buddy/assistant/TokenStatsCore.java tools/test/TokenStatsTest.java
java -cp "$classes" app.buddy.assistant.TokenStatsTest
