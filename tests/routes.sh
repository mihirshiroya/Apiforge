#!/usr/bin/env bash
# Exercise the live Redis snapshot reader on a unique, temporary tenant.
set -euo pipefail
tenant=$(node -p 'crypto.randomUUID()')
id=$(node -p 'crypto.randomUUID()')
headers=$(mktemp)
redis() { docker compose exec -T redis redis-cli "$@"; }
cleanup() {
  redis HDEL forge:routes:v1 "$id" >/dev/null
  rm -f "$headers"
}
trap cleanup EXIT
redis HSET forge:routes:v1 "$id" "{\"tenant\":\"$tenant\",\"id\":\"$id\",\"slug\":\"demo\",\"major\":1,\"upstream\":\"https://mock.apiforge.test\",\"operations\":[\"GET /pets/{id}\"],\"state\":\"PUBLISHED\",\"revision\":1}" >/dev/null
url=http://127.0.0.1:8081/demo/v1/pets/7
start=$(node -p 'Date.now()')
for attempt in {1..50}; do
  if [[ $(curl --max-time 2 -s -D "$headers" -H "Host: $tenant.localhost" "$url") == /pets/7 ]]; then
    elapsed=$(( $(node -p 'Date.now()') - start ))
    echo "Route loaded in $elapsed ms"
    test "$elapsed" -lt 5000
    grep -iq '^X-Request-ID: ' "$headers"
    grep -iq '^X-API-Version: v1' "$headers"
    test "$(curl -s -o /dev/null -w '%{http_code}' "$url")" = 404
    exit 0
  fi
  sleep 0.1
done
echo 'Gateway did not load temporary route' >&2
exit 1
