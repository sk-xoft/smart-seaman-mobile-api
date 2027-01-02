#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

is_jdk25() {
  local version
  version=$("$1/javac" -version 2>&1) || return 1
  [[ "$version" =~ ^javac[[:space:]]25([.+-]|$) && -x "$1/java" ]]
}

# Prefer the deployment user's configured JDK, including installations outside PATH.
for candidate in "${JAVA_HOME:-}" /usr/lib/jvm/*25* /opt/jdk-25* \
    /Library/Java/JavaVirtualMachines/*25*/Contents/Home "$HOME"/.jdks/*25*/*/Contents/Home; do
  if [[ -n "$candidate" ]] && is_jdk25 "$candidate/bin"; then
    export JAVA_HOME="$candidate"
    export PATH="$JAVA_HOME/bin:$PATH"
    echo "Building with JDK 25 from $JAVA_HOME"
    exec "${MVN_CMD:-./mvnw}" "$@"
  fi
done

if [[ -z "${JAVA_HOME:-}" ]] && command -v javac >/dev/null && is_jdk25 "$(dirname "$(command -v javac)")"; then
  exec "${MVN_CMD:-./mvnw}" "$@"
fi

if [[ -n "${MVN_CMD:-}" ]]; then
  echo "Set JAVA_HOME to JDK 25 for MVN_CMD, or unset MVN_CMD to build in Docker." >&2
  exit 1
fi

echo "No host JDK 25 found. Building with the Maven wrapper in Docker."
mkdir -p "$HOME/.m2"
exec docker run --rm --user "$(id -u):$(id -g)" \
  --env HOME=/tmp --env MAVEN_USER_HOME=/tmp/.m2 --env MAVEN_OPTS=-Duser.home=/tmp \
  --volume "$HOME/.m2:/tmp/.m2" --volume "$PWD:/workspace" --workdir /workspace \
  eclipse-temurin:25-jdk ./mvnw "$@"
