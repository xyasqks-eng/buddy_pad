#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac --release 11 -encoding UTF-8 -d "$classes" \
  app/src/main/java/app/buddy/assistant/ChatOrganization.java tools/test/ChatOrganizationTest.java
java -cp "$classes" app.buddy.assistant.ChatOrganizationTest
