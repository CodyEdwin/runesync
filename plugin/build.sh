#!/bin/sh
# Builds the RuneSync RuneLite plugin (plugin/build/runesync.jar): a RuneLite plugin
# with an embedded Quarkus 3 web server, the RuneSync website and an H2 database.
#
# Requirements: JDK 17+ (JAVA_HOME or javac on PATH), Maven 3.9+ (mvn on PATH, or
# downloaded automatically into plugin/.maven on first use) and a RuneLite client jar.
#
# RuneLite jar lookup: $RL, ../runelite-mobile/.../runelite.jar, ~/.runelite/runelite.jar
# Override the client:  RL="$HOME/.runelite/runelite.jar" ./plugin/build.sh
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

if [ -z "${JAVA_HOME:-}" ]; then
    for candidate in /usr/lib/jvm/java-21-openjdk-arm64 /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/java-17-openjdk; do
        if [ -x "$candidate/bin/javac" ]; then
            JAVA_HOME="$candidate"
            break
        fi
    done
fi
JAVAC="${JAVAC:-${JAVA_HOME:+$JAVA_HOME/bin/}javac}"
JAR="${JAR:-$(dirname "$JAVAC")/jar}"
export JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$JAVAC")")}"

MVN_BIN="${MVN:-}"
if [ -z "$MVN_BIN" ]; then
    if command -v mvn >/dev/null 2>&1; then
        MVN_BIN="$(command -v mvn)"
    elif [ -x "$HERE/.maven/apache-maven-3.9.16/bin/mvn" ]; then
        MVN_BIN="$HERE/.maven/apache-maven-3.9.16/bin/mvn"
    else
        echo "Maven not found; downloading Apache Maven 3.9.16 into plugin/.maven ..."
        mkdir -p "$HERE/.maven"
        curl -fsSL "https://dlcdn.apache.org/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.tar.gz" | tar xz -C "$HERE/.maven"
        MVN_BIN="$HERE/.maven/apache-maven-3.9.16/bin/mvn"
    fi
fi

# Make the local RuneLite client jar available as a Maven artifact (provided scope).
RL_ARTIFACT="$HOME/.m2/repository/net/runelite/runelite/1.13.9/runelite-1.13.9.jar"
if [ ! -f "$RL_ARTIFACT" ]; then
    "$MVN_BIN" -q -B install:install-file -Dfile="$RL" -DgroupId=net.runelite -DartifactId=runelite -Dversion=1.13.9 -Dpackaging=jar
fi

# 1. Quarkus application uber-jar (embedded web server + website + seed data).
(cd "$HERE" && "$MVN_BIN" -q -B -DskipTests package)
UBER="$HERE/target/runesync-2.0.0-runner.jar"
if [ ! -f "$UBER" ]; then
    echo "Quarkus build did not produce $UBER" >&2
    exit 1
fi

# 2. RuneLite plugin classes, compiled against the RuneLite jar only. RuneLite's sideloaded plugin
#    loader loads every class in the plugin jar and aborts if any class fails, so the plugin jar
#    must contain only these small RuneLite-facing classes; the Quarkus app is nested instead.
CLASSES="$HERE/target/plugin-classes"
rm -rf "$CLASSES"
mkdir -p "$CLASSES"
find "$HERE/src/plugin/java" -name '*.java' | sort > "$HERE/target/plugin-sources.txt"
"$JAVAC" --release 17 -encoding UTF-8 -nowarn -cp "$RL" -d "$CLASSES" @"$HERE/target/plugin-sources.txt"

# 3. Assemble the plugin jar: plugin classes + nested runesync-app.jar resource.
STAGE="$HERE/target/plugin-jar"
rm -rf "$STAGE"
mkdir -p "$STAGE" "$HERE/build"
cp -R "$CLASSES/." "$STAGE/"
cp "$UBER" "$STAGE/runesync-app.jar"
MANIFEST="$HERE/target/plugin-manifest.mf"
printf 'Manifest-Version: 1.0\nImplementation-Title: RuneSync\nImplementation-Version: 2.0.0\nMain-Class: net.runelite.client.plugins.runesync.RuneSyncBridge\n\n' > "$MANIFEST"
"$JAR" cfm "$HERE/build/runesync.jar" "$MANIFEST" -C "$STAGE" .
echo "Built $HERE/build/runesync.jar (RuneLite plugin + nested Quarkus app jar)"
if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$HERE/build/runesync.jar"
fi
