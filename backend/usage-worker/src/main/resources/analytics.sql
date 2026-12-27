CREATE MATERIALIZED VIEW IF NOT EXISTS traffic_UNIT
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMM(bucket)
ORDER BY (tenant_id,bucket,version_id,consumer)
TTL bucket + INTERVAL 90 DAY
POPULATE AS SELECT tenant_id, toStartOfUNIT(at) as bucket, version_id,
ifNull(subscription_id,toUUID('00000000-0000-0000-0000-000000000000')) AS consumer,
uniqExactState(event_id) AS calls,
uniqExactIfState(event_id,status>=500) AS failures,
quantilesTDigestState(0.5,0.95,0.99)(latency_ms) AS latency
FROM request_events GROUP BY tenant_id,bucket,version_id,consumer
