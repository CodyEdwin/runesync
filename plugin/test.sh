#!/bin/sh
# Build the plugin, compile the Java logic tests and run them against the RuneLite jar.
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
"$HERE/build.sh" >/dev/null
if [ -z "${RL:-}" ]; then
    for candidate in \
        "$ROOT/../runelite-mobile/runelite/src/main/assets/components/runelite/runelite.jar" \
        "$HOME/.runelite/runelite.jar"
    do
        if [ -f "$candidate" ]; then RL="$candidate"; break; fi
    done
fi
if [ -z "${RL:-}" ] || [ ! -f "$RL" ]; then
    echo "plugin/test.sh: RuneLite jar not found; set RL=/path/to/runelite.jar" >&2
    exit 1
fi
if [ -x /usr/lib/jvm/java-21-openjdk-arm64/bin/javac ]; then
    JAVAC=/usr/lib/jvm/java-21-openjdk-arm64/bin/javac
    JAVA=/usr/lib/jvm/java-21-openjdk-arm64/bin/java
else
    JAVAC="$(command -v javac)"
    JAVA="$(command -v java)"
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
find "$ROOT/tests/java" -name '*.java' | sort > "$OUT/sources.txt"
"$JAVAC" --release 11 -encoding UTF-8 -nowarn -cp "$ROOT/plugin/build/runeprogress.jar:$RL" -d "$OUT/classes" @"$OUT/sources.txt"
"$JAVA" -cp "$OUT/classes:$ROOT/plugin/build/runeprogress.jar:$RL" net.runelite.client.plugins.runeprogress.PluginLogicTest
