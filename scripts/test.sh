#!/bin/sh
# Run the RuneSync test suites.
#   ./scripts/test.sh            build plugin + Java logic tests + embedded server contract + JS unit tests
#   ./scripts/test.sh e2e        also run Playwright browser E2E against the built plugin jar's website
# Requirements: JDK 17+, Maven 3.9+, a RuneLite client jar (see plugin/build.sh), Node 20+ for JS/E2E tests.
set -eu
HERE="$(cd "$(dirname "$0")/.." && pwd)"
cd "$HERE"
MODE="${1:-all}"
NODE_BIN="${NODE:-node}"

echo "== Build RuneSync plugin (Quarkus uber-jar + RuneLite plugin classes) =="
sh plugin/build.sh

RL_JAR="${RL:-}"
if [ -z "$RL_JAR" ]; then
    for candidate in \
        "$HERE/../runelite-mobile/runelite/src/main/assets/components/runelite/runelite.jar" \
        "$HOME/.runelite/runelite.jar" \
        "/usr/share/runelite/runelite.jar"
    do
        if [ -f "$candidate" ]; then
            RL_JAR="$candidate"
            break
        fi
    done
fi
if [ -z "$RL_JAR" ] || [ ! -f "$RL_JAR" ]; then
    echo "Could not find a RuneLite jar. Set RL=/path/to/runelite.jar" >&2
    exit 1
fi

if [ -z "${JAVA_HOME:-}" ]; then
    for candidate in /usr/lib/jvm/java-21-openjdk-arm64 /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/java-17-openjdk; do
        if [ -x "$candidate/bin/javac" ]; then
            JAVA_HOME="$candidate"
            break
        fi
    done
fi
JAVAC="${JAVAC:-${JAVA_HOME:+$JAVA_HOME/bin/}javac}"
JAVA="${JAVA:-$(dirname "$JAVAC")/java}"
PLUGIN_JAR="$HERE/plugin/build/runesync.jar"
RUNNER_JAR="$HERE/plugin/target/runesync-2.1.0-runner.jar"
TEST_OUT="$HERE/tests/build/classes"

echo "== Compile Java tests =="
rm -rf "$TEST_OUT"
mkdir -p "$TEST_OUT"
find "$HERE/tests/java" -name '*.java' | sort > "$HERE/tests/build/sources.txt"
"$JAVAC" --release 17 -encoding UTF-8 -nowarn -cp "$RL_JAR:$PLUGIN_JAR:$RUNNER_JAR" -d "$TEST_OUT" @"$HERE/tests/build/sources.txt"
CP="$TEST_OUT:$PLUGIN_JAR:$RUNNER_JAR:$RL_JAR"

echo "== Java logic tests (plugin helpers + embedded server logic) =="
"$JAVA" -Xmx768m -cp "$CP" net.runelite.client.plugins.runesync.RuneSyncLogicTest

echo "== RuneLite-style plugin scan + embedded server contract tests (RuneLite-like classloader) =="
PORT=$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()')
DATA="$(mktemp -d)"
"$JAVA" -Xmx1g -cp "$CP" net.runelite.client.plugins.runesync.RuneSyncContractTest run "$RL_JAR" "$PLUGIN_JAR" "$PORT" "$DATA"
rm -rf "$DATA"

if command -v "$NODE_BIN" >/dev/null 2>&1; then
    echo "== JavaScript unit tests =="
    "$NODE_BIN" --test tests/js/
else
    echo "== JavaScript unit tests skipped (Node not found; set NODE=/path/to/node) =="
fi

if [ "$MODE" = "e2e" ]; then
    if command -v "$NODE_BIN" >/dev/null 2>&1; then
        echo "== Playwright E2E tests (website served by the built plugin jar) =="
        "$NODE_BIN" tests/e2e/run.mjs
    else
        echo "E2E tests need Node (set NODE=/path/to/node)" >&2
        exit 1
    fi
fi

echo "All selected test suites passed."
