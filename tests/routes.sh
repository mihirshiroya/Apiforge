#!/usr/bin/env bash
# Exercise the live Redis snapshot reader on a unique, temporary tenant.
set -euo pipefail
tenant=$(node -p 'crypto.randomUUID()')
id=$(node -p 'crypto.randomUUID()')
headers=$(mktemp)
secret=$(node -p 'crypto.randomBytes(22).toString("hex")')
digest=$(SECRET="$secret" node -p 'crypto.createHmac("sha256",process.env.FORGE_PEPPER).update(process.env.SECRET).digest("hex")')
cache="forge:key:$tenant:$id"
redis() { docker compose exec -T redis redis-cli "$@"; }
cleanup() {
  redis HDEL forge:routes:v1 "$id" >/dev/null
  redis DEL "$cache" "used:$tenant:$id" >/dev/null
  rm -f "$headers"
}
trap cleanup EXIT
redis HSET forge:routes:v1 "$id" "{\"tenant\":\"$tenant\",\"id\":\"$id\",\"slug\":\"demo\",\"major\":1,\"upstream\":\"https://mock.apiforge.test\",\"operations\":[\"GET /pets/{id}\"],\"state\":\"PUBLISHED\",\"revision\":1}" >/dev/null
redis SET "$cache" "{\"tenant\":\"$tenant\",\"version\":\"$id\",\"subscription\":\"$id\",\"environment\":\"test\",\"methods\":\"GET\",\"rate\":10,\"burst\":20,\"quota\":10000,\"soft\":false,\"expires\":$(( $(date +%s) + 120 )),\"digest\":\"$digest\"}" EX 120 >/dev/null
call() { curl --max-time 2 -s -H "X-API-Key: apf_test_${id}_$secret" -H "Host: $tenant.localhost" "$@"; }
url=http://127.0.0.1:8081/demo/v1/pets/7
start=$(node -p 'Date.now()')
for attempt in {1..50}; do
  if [[ $(call -D "$headers" "$url") == /pets/7 ]]; then
    elapsed=$(( $(node -p 'Date.now()') - start ))
    echo "Route loaded in $elapsed ms"
    test "$elapsed" -lt 5000
    grep -iq '^X-Request-ID: ' "$headers"
    grep -iq '^X-API-Version: v1' "$headers"
    test "$(curl -s -o /dev/null -w '%{http_code}' "$url")" = 404
    redis DEL "$cache" >/dev/null
    test "$(call -o /dev/null -w '%{http_code}' "$url")" = 401
    if [[ ${CHECK_EVENTS:-} == 1 ]]; then
      for attempt in {1..30}; do
        counts=$(curl -fsS -H 'X-ClickHouse-User: default' -H 'X-ClickHouse-Key: local-only' http://127.0.0.1:8123/ --data-binary "SELECT countIf(status=200 AND billable),countIf(status=401 AND NOT billable) FROM request_events FINAL WHERE tenant_id='$tenant' AND path_template='/demo/v1/pets/{id}'")
        if [[ "$counts" == $'1\t1' ]]; then break; fi
        sleep 1
      done
      test "$counts" = $'1\t1'
    fi
    if [[ ${CHECK_EVENTS:-} == 1 && ${BURST_TEST:-} != 1 && ${SOAK_TEST:-} != 1 ]]; then
      demo_grant() {
        local sub
        sub=$(node -p 'crypto.randomUUID()')
        redis SET "$cache" "{\"tenant\":\"$tenant\",\"version\":\"$id\",\"subscription\":\"$sub\",\"environment\":\"test\",\"methods\":\"GET\",\"rate\":20,\"burst\":20,\"quota\":$1,\"soft\":false,\"expires\":$(( $(date +%s) + 120 )),\"digest\":\"$digest\"}" EX 120 >/dev/null
      }
      status() { call -o /dev/null -w '%{http_code}' "$1"; }
      demo_grant 1
      test "$(status "$url")" = 200
      test "$(status "$url")" = 429
      demo_grant 100
      for attempt in {1..6}; do
        code=$(status "${url%/*}/fault")
        if [[ $code == 503 ]]; then break; fi
        test "$code" = 502
      done
      test "$(status "$url")" = 503
      echo 'Verified quota denial and open circuit'
    fi
    if [[ ${BURST_TEST:-} == 1 ]]; then
      sleep 3
      export TEST_KEY="apf_test_${id}_$secret" TENANT=$tenant
      redis SET "$cache" "{\"tenant\":\"$tenant\",\"version\":\"$id\",\"subscription\":\"$tenant\",\"environment\":\"test\",\"methods\":\"GET\",\"rate\":10000,\"burst\":500,\"quota\":100,\"soft\":false,\"expires\":$(( $(date +%s) + 120 )),\"digest\":\"$digest\"}" EX 120 >/dev/null
      k6 run --quiet tests/k6/burst.js
      bucket=$(node -p "crypto.randomUUID()")
      redis SET "$cache" "{\"tenant\":\"$tenant\",\"version\":\"$id\",\"subscription\":\"$bucket\",\"environment\":\"test\",\"methods\":\"GET\",\"rate\":1,\"burst\":100,\"quota\":1000,\"soft\":false,\"expires\":$(( $(date +%s) + 120 )),\"digest\":\"$digest\"}" EX 120 >/dev/null
      k6 run --quiet -e RATE_TEST=1 tests/k6/burst.js
    fi
    if [[ ${SOAK_TEST:-} == 1 ]]; then
      export TEST_KEY="apf_test_${id}_$secret" TENANT=$tenant
      redis SET "$cache" "{\"tenant\":\"$tenant\",\"version\":\"$id\",\"subscription\":\"$tenant\",\"environment\":\"test\",\"methods\":\"GET\",\"rate\":10000,\"burst\":10000,\"quota\":100000000,\"soft\":false,\"expires\":$(( $(date +%s) + 86400 )),\"digest\":\"$digest\"}" EX 86400 >/dev/null
      k6 run --quiet tests/k6/soak.js
    fi
    exit 0
  fi
  sleep 0.1
done
echo 'Gateway did not load temporary route' >&2
exit 1
