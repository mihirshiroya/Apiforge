#!/usr/bin/env bash
set -euo pipefail
# Use an isolated, disposable ClickHouse container for the benchmark.
cid=$(docker run --rm -d -e CLICKHOUSE_PASSWORD=local-only clickhouse/clickhouse-server:25.8)
trap 'docker stop "$cid" >/dev/null' EXIT
query() { docker exec -i "$cid" clickhouse-client --password local-only --query "$1"; }
for i in {1..60}; do
 if query 'SELECT 1' >/dev/null 2>&1; then break; fi
 sleep 1
done
schema=$(curl -fsS -H 'X-ClickHouse-User: default' -H 'X-ClickHouse-Key: local-only' http://127.0.0.1:8123/ -d 'SHOW CREATE TABLE request_events FORMAT TSVRaw')
query "$schema"
for unit in Minute Hour; do query "$(sed "s/UNIT/$unit/g" backend/usage-worker/src/main/resources/analytics.sql)"; done
tenant=$(node -p 'crypto.randomUUID()')
before=$(date +%s%3N)
query "INSERT INTO request_events SELECT generateUUIDv4(),toString(generateUUIDv4()),toInt64(toUnixTimestamp(now())-number*25)*1000,toUUID('$tenant'),toUUID('$tenant'),NULL,NULL,'GET','/pets',if(number%10=0,500,200),number%500,0,42,true FROM numbers(100000)"
test "$(query "SELECT uniqExactMerge(calls) FROM traffic_Minute WHERE tenant_id='$tenant'")" = 100000
lag=$(( $(date +%s%3N) - before ))
before=$(date +%s%3N)
query "SELECT bucket AS label,uniqExactMerge(calls) AS requests,uniqExactIfMerge(failures) AS errors,quantilesTDigestMerge(0.5,0.95,0.99)(latency) AS ms FROM traffic_Hour WHERE tenant_id='$tenant' AND bucket>=now()-toIntervalDay(30) GROUP BY label ORDER BY label FORMAT JSON" | python3 -c 'import json,sys; rows=json.load(sys.stdin)["data"]; assert sum(int(x["requests"]) for x in rows)==100000 and sum(int(x["errors"]) for x in rows)==10000'
elapsed=$(( $(date +%s%3N) - before ))
echo "100000 events visible after $lag ms. 30-day query took $elapsed ms."
test "$elapsed" -lt 2000
test "$lag" -lt 30000
