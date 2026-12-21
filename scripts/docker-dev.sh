#!/usr/bin/env bash
set -euo pipefail

maven() {
  mvn -B -Daether.connector.connectTimeout=10000 \
    -Daether.connector.requestTimeout=30000 -DskipTests "$@"
}

fingerprint() {
  # Poll content rather than filesystem events so Docker Desktop mounts work too.
  { find src/main -type f -print0 | sort -z | xargs -0 -r sha256sum; sha256sum pom.xml; } | sha256sum
}

watch_sources() {
  local previous="$1" current
  while sleep 2; do
    current="$(fingerprint)"
    [[ "$current" != "$previous" ]] || continue
    previous="$current"
    echo "[reload] Source changed; compiling..."
    # Clear output so deleted classes/resources are not retained.
    if maven clean compile; then
      touch target/classes/.reloadtrigger
      echo "[reload] Compile succeeded; DevTools restart requested."
    else
      echo "[reload] Compile failed; fix source and save again." >&2
    fi
  done
}

initial="$(fingerprint)"
echo "[startup] Compiling application; dependency downloads appear below."
maven clean compile
touch target/classes/.reloadtrigger

app_pid=""
watch_pid=""
cleanup() {
  [[ -z "$watch_pid" ]] || kill "$watch_pid" 2>/dev/null || true
  [[ -z "$app_pid" ]] || kill "$app_pid" 2>/dev/null || true
  wait || true
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

echo "[startup] Starting Spring Boot. Wait for the Started/Tomcat messages."
maven spring-boot:run &
app_pid=$!
watch_sources "$initial" &
watch_pid=$!
wait "$app_pid"
