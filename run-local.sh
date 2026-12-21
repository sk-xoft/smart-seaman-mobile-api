#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

CONFIG_DIR="${CONFIG_DIR:-$SCRIPT_DIR/../config/mobile-api/non-prod}"
for file in "$CONFIG_DIR/.env" "$CONFIG_DIR/smart-seaman-firebase.json"; do
  if [[ ! -f "$file" ]]; then
    echo "Required file not found: $file" >&2
    exit 1
  fi
done
CONFIG_DIR="$(cd "$CONFIG_DIR" && pwd)"

docker build -f Dockerfile.dev -t smart-seaman-mobile-api:dev .
# Replace only the local API container, retaining the Maven dependency cache.
if docker container inspect smart-seaman-mobile-api >/dev/null 2>&1; then
  docker rm -f smart-seaman-mobile-api
fi
docker run --name smart-seaman-mobile-api -d \
  --init \
  --env-file "$CONFIG_DIR/.env" \
  --mount "type=bind,source=$CONFIG_DIR/smart-seaman-firebase.json,target=/app/firebase.json,readonly" \
  --mount "type=bind,source=$SCRIPT_DIR/src,target=/workspace/src,readonly" \
  --mount "type=bind,source=$SCRIPT_DIR/pom.xml,target=/workspace/pom.xml,readonly" \
  --mount type=volume,source=smart-seaman-mobile-api-maven,target=/root/.m2 \
  -e FCM_CREDENTIAL_FILE=/app/firebase.json \
  -e SERVER_PORT=8080 \
  -e SPRING_DEVTOOLS_RESTART_ENABLED=true \
  -e SPRING_DEVTOOLS_RESTART_TRIGGERFILE=.reloadtrigger \
  -p 8080:8080/tcp \
  smart-seaman-mobile-api:dev

echo "API: http://localhost:8080"
echo "Watch startup/reload: docker logs -f smart-seaman-mobile-api"
