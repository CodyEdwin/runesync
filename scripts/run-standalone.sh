#!/bin/sh
# Runs the built RuneSync plugin jar as a standalone server (development / browser preview).
# In normal use RuneLite runs it, so this is only for working on the website without the game.
#   ./scripts/run-standalone.sh [port] [data-dir]
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${1:-${RUNESYNC_PORT:-8765}}"
DATA="${2:-${RUNESYNC_DATA_DIR:-$HOME/.runelite/runesync}}"
JAR="$HERE/plugin/build/runesync.jar"
if [ ! -f "$JAR" ]; then
    sh "$HERE/plugin/build.sh"
fi
if [ -z "${JAVA_HOME:-}" ]; then
    for candidate in /usr/lib/jvm/java-21-openjdk-arm64 /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/java-17-openjdk; do
        if [ -x "$candidate/bin/java" ]; then
            JAVA_HOME="$candidate"
            break
        fi
    done
fi
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/}java}"
exec "$JAVA" -Xmx512m \
    "-Drunesync.port=$PORT" "-Dquarkus.http.port=$PORT" \
    "-Drunesync.data.dir=$DATA" \
    -jar "$JAR"
