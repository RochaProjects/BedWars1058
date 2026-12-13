#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"

MAVEN_OPTS="${MAVEN_OPTS:--Xmx768m -XX:ActiveProcessorCount=2}" mvn -DskipTests package
(
  cd paper-26.3
  ./gradlew --no-daemon --max-workers=1 clean compileJava
)

adapter_classes="$repo_root/paper-26.3/build/classes/java/main"
# Shade 3.5 cannot parse Java 25 class files. Add the Paper 26.3 classes after
# Maven has produced the relocated core jar; these classes only reference the
# unrelocated BedWars API and Paper's provided API/NMS.
plugin_jar="$repo_root/bedwars-plugin/target/bedwars-plugin-26.3-SNAPSHOT.jar"
(cd "$adapter_classes" && zip -q -u "$plugin_jar" $(find com/andrei1058/bedwars/support/version/v26_3 -type f -print))

echo "Built Paper 26.3 plugin: $repo_root/bedwars-plugin/target/bedwars-plugin-26.3-SNAPSHOT.jar"
