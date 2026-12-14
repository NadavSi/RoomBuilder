#!/usr/bin/env bash
# Renders the app's screens with sample data (no phone, no APK) and builds a page of them:
#   build/screenshots/index.html + *.png
set -euo pipefail
cd "$(dirname "$0")/.."
docker run --rm -v "$PWD:/app" -v athena-gradle:/gradle -v roombuilder-m2:/root/.m2 \
  -v roombuilder-android-keys:/root/.android -w /app athena-android-build \
  sh -c "rm -rf app/build/screenshots; gradle testDebugUnitTest --tests com.roombuilder.app.ScreenshotTest \
    --no-daemon -q -Pkotlin.compiler.execution.strategy=in-process; s=\$?; chown -R $(id -u):$(id -g) app/build/screenshots 2>/dev/null; exit \$s"
python3 -I scripts/screenshots_page.py app/build/screenshots "${1:-}"
