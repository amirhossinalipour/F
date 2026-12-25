#!/usr/bin/env bash
set -euo pipefail
GRADLE_VERSION="8.13"
CACHE_ROOT="${GRADLE_USER_HOME:-$HOME/.gradle}/masir-wrapper"
GRADLE_HOME="$CACHE_ROOT/gradle-$GRADLE_VERSION"
if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
  mkdir -p "$CACHE_ROOT"
  ZIP="$CACHE_ROOT/gradle-$GRADLE_VERSION-bin.zip"
  echo "Downloading Gradle $GRADLE_VERSION..."
  curl --fail --location --retry 3 "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" --output "$ZIP"
  unzip -q -o "$ZIP" -d "$CACHE_ROOT"
  rm -f "$ZIP"
fi
exec "$GRADLE_HOME/bin/gradle" "$@"
