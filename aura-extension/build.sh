#!/bin/bash
# Build reproduzivel da extensao neste ambiente (Maven; Gradle do Lite
# nao roda aqui - daemon nao conecta). Compila a API do Lite a partir
# do checkout irmao ../../AuraEssentials_Lite quando presente e depois
# empacota a extensao contra ela (compile-only; o host fornece).
# Sem o checkout irmao, aponte AURA_API_JAR para qualquer jar slim do
# AuraEssentials Lite.
set -euo pipefail
cd "$(dirname "$0")"
if [ -z "${JAVA_HOME:-}" ] && [ -x "$HOME/workspace/.tools/jdk21/bin/java" ]; then
  export JAVA_HOME="$HOME/workspace/.tools/jdk21"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$HOME/workspace/.tools/apache-maven-3.9.9/bin:$PATH"
MVN="$(command -v mvn)"
# Repo local do Maven segue o $HOME de quem builda (nada de caminho
# fixo de outra maquina); MAVEN_REPO_LOCAL sobrescreve.
MAVEN_REPO_LOCAL="${MAVEN_REPO_LOCAL:-$HOME/.m2/repository}"
mkdir -p target
API_JAR="${AURA_API_JAR:-target/aura-api.jar}"
if [ -z "${AURA_API_JAR:-}" ] && [ -d ../../AuraEssentials_Lite/api/src/main/java ]; then
  # Fetch paper-api (provided) into the local Maven repo first.
  (cd /tmp && "$MVN" -q -Dmaven.repo.local="$MAVEN_REPO_LOCAL" dependency:get \
    -Dartifact=io.papermc.paper:paper-api:1.21.10-R0.1-SNAPSHOT \
    -DremoteRepositories=papermc::default::https://repo.papermc.io/repository/maven-public/)
  PAPER_JAR="$(find "$MAVEN_REPO_LOCAL/io/papermc/paper/paper-api" -name 'paper-api-*.jar' 2>/dev/null | grep -v sources | sort | tail -1 || true)"
  rm -rf target/api-classes && mkdir -p target/api-classes
  find ../../AuraEssentials_Lite/api/src/main/java -name '*.java' > target/api-sources.txt
  CP="$(find "$MAVEN_REPO_LOCAL" -name '*.jar' 2>/dev/null | grep -v sources | tr '\n' ':' || true)"
  "$JAVA_HOME/bin/javac" -encoding UTF-8 --release 21 -cp "$PAPER_JAR:$CP" \
    -d target/api-classes @target/api-sources.txt
  "$JAVA_HOME/bin/jar" --create --file target/aura-api.jar -C target/api-classes .
  API_JAR="$PWD/target/aura-api.jar"
fi
"$MVN" -Dmaven.repo.local="$MAVEN_REPO_LOCAL" -Daura.api.jar="$API_JAR" test package
echo "Jar: target/rocha-minigames-2.3.1.jar"
