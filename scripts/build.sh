#!/usr/bin/env bash
# 构建 Silent。需要 JDK 21 + Android SDK（platforms/android-37.2、build-tools 37.0.0）。
set -euo pipefail
cd "$(dirname "$0")/.."

: "${JAVA_HOME:?请先设置 JAVA_HOME 指向 JDK 21}"
export PATH="$JAVA_HOME/bin:$PATH"

if [ -x ./gradlew ]; then
  GRADLE=./gradlew
else
  GRADLE="${GRADLE_BIN:-gradle}"
fi

"$GRADLE" :app:assembleRelease "$@"
echo "产物: app/build/outputs/apk/release/app-release.apk"
