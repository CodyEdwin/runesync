#!/bin/sh
# Builds plugin/build/runeprogress.jar (Java 11 bytecode) against RuneLite.
#
# Defaults to the RuneLite jar bundled in ../runelite-mobile. Override RL to
# compile against another RuneLite client jar, e.g.:
#   RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"

if [ -z "${RL:-}" ]; then
    for candidate in \
        "$ROOT/../runelite-mobile/runelite/src/main/assets/components/runelite/runelite.jar" \
        "$HOME/.runelite/runelite.jar" \
        "/usr/share/runelite/runelite.jar"
    do
        if [ -f "$candidate" ]; then
            RL="$candidate"
            break
        fi
    done
fi
if [ -z "${RL:-}" ] || [ ! -f "$RL" ]; then
    echo "Could not find a RuneLite jar. Set RL=/path/to/runelite.jar" >&2
    exit 1
fi

if [ -z "${JAVAC:-}" ]; then
    if [ -x /usr/lib/jvm/java-21-openjdk-arm64/bin/javac ]; then
        JAVAC=/usr/lib/jvm/java-21-openjdk-arm64/bin/javac
        JAR=/usr/lib/jvm/java-21-openjdk-arm64/bin/jar
    else
        JAVAC="$(command -v javac)"
        JAR="$(command -v jar)"
    fi
fi
JAR="${JAR:-$(dirname "$JAVAC")/jar}"

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
find "$HERE/src" -name '*.java' | sort > "$OUT/sources.txt"
mkdir -p "$OUT/classes"
"$JAVAC" --release 11 -encoding UTF-8 -nowarn -cp "$RL" -d "$OUT/classes" @"$OUT/sources.txt"
if [ -d "$HERE/resources" ]; then
    cp -R "$HERE/resources/." "$OUT/classes/"
fi
mkdir -p "$HERE/build"
"$JAR" cf "$HERE/build/runeprogress.jar" -C "$OUT/classes" .
echo "Built $HERE/build/runeprogress.jar against $RL"
if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$HERE/build/runeprogress.jar"
fi
