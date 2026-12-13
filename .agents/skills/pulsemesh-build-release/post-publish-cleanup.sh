#!/usr/bin/env bash
# Run right after a PUBLIC release is published and verified. Deletes only things that regenerate,
# because release builds and test runs fill the disk (a full disk makes tests fail with "No space left on device").
# Never touches: keystores, signing secrets, Gradle dependency cache (modules-2), scratch backups, source files.
# Usage: SCRATCH_DIR=/path/to/scratchpad .agents/skills/pulsemesh-build-release/post-publish-cleanup.sh
set -u
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
before=$(df -k "$ROOT" | awk 'NR==2{print $4}')

(cd "$ROOT" && ./gradlew --stop >/dev/null 2>&1 || true)

# Project build output (APKs are already on GitHub) and test results
rm -rf "$ROOT/app/build" "$ROOT/shared/build" "$ROOT/build" "$ROOT/.gradle/configuration-cache" 2>/dev/null

# Gradle build cache and Robolectric temp files
rm -rf "$HOME/.gradle/caches/build-cache-1" 2>/dev/null
find "${TMPDIR:-/tmp}" -maxdepth 1 -name 'robolectric-*' -exec rm -rf {} + 2>/dev/null

# Scratch release folders and logs made while building
if [ -n "${SCRATCH_DIR:-}" ] && [ -d "$SCRATCH_DIR" ]; then
  find "$SCRATCH_DIR" -maxdepth 1 \( -name 'rel*' -o -name '*.log' -o -name '*.done' \) -exec rm -rf {} + 2>/dev/null
fi

# Package-manager cache
npm cache clean --force >/dev/null 2>&1 || true

after=$(df -k "$ROOT" | awk 'NR==2{print $4}')
echo "Cleanup done. Free space: $((before/1024)) MB -> $((after/1024)) MB"
