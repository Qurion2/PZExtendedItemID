#!/usr/bin/env bash
# Builds ExtendedItemIDs jars for ZombieBuddy 2.x and 3.x.
# Usage: ./build.sh /path/to/projectzomboid.jar
set -euo pipefail
cd "$(dirname "$0")"
GAME_JAR="${1:?pass path to projectzomboid.jar}"
JAVAC="${JAVAC:-javac}"
JAR="${JARTOOL:-jar}"

rm -rf build && mkdir -p build dist/42/media/java dist/common
for v in zb2 zb3; do
  # stubs: compile-only, never packaged
  $JAVAC -d "build/stubs-$v" $(find "stubs/$v" -name '*.java')
  $JAVAC --release 25 -g -Xlint:all -d "build/classes-$v" \
    -cp "$GAME_JAR:build/stubs-$v" \
    $(find src/common "src/$v" -name '*.java')
done
$JAR --create --file dist/42/media/java/ExtendedItemIDs-zb2.jar -C build/classes-zb2 .
$JAR --create --file dist/42/media/java/ExtendedItemIDs.jar     -C build/classes-zb3 .
cp mod.info dist/42/mod.info
echo "Built:"; ls -la dist/42/media/java
