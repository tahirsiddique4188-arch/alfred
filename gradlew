#!/bin/sh
# Lightweight Gradle wrapper: reads gradle/wrapper/gradle-wrapper.properties,
# downloads the matching Gradle distribution once, then runs it.
set -e

APP_HOME="$(cd "$(dirname "$0")" && pwd -P)"
PROPS="$APP_HOME/gradle/wrapper/gradle-wrapper.properties"

URL="$(sed -n 's/^distributionUrl=//p' "$PROPS" | sed 's/\\:/:/g')"
if [ -z "$URL" ]; then
  echo "ERROR: distributionUrl missing in $PROPS" >&2
  exit 1
fi

NAME="$(basename "$URL" .zip)"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/$NAME"

if [ ! -x "$CACHE/bin/gradle" ]; then
  echo "Downloading $NAME ..."
  mkdir -p "$CACHE"
  TMP="$(mktemp -d)"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL "$URL" -o "$TMP/gradle.zip"
  else
    wget -q "$URL" -O "$TMP/gradle.zip"
  fi
  unzip -q "$TMP/gradle.zip" -d "$TMP"
  cp -r "$TMP"/gradle-*/. "$CACHE"/
  rm -rf "$TMP"
fi

exec "$CACHE/bin/gradle" "$@"
