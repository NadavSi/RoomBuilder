#!/usr/bin/env bash
# Builds with the Android build image (no local JDK or SDK needed): scripts/build.sh [gradle tasks...]
# Defaults to assembleDebug. The parent folder is mounted so the APK copy to ../apks/RoomBuilder works.
set -euo pipefail
cd "$(dirname "$0")/.."
docker run --rm -v "$PWD/..:/work" -v athena-gradle:/gradle -v roombuilder-m2:/root/.m2 \
  -v roombuilder-android-keys:/root/.android -w /work/RoomBuilder athena-android-build \
  sh -c "gradle ${*:-assembleDebug} --no-daemon -q -Pkotlin.compiler.execution.strategy=in-process; s=\$?; \
    chown -R $(id -u):$(id -g) app/build .gradle ../apks 2>/dev/null; exit \$s"
