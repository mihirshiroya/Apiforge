-- 13 equally sized rolling windows. Bucket 0 is current. Empty windows count as zero.
WITH buckets AS (
    SELECT key_id,
           intDiv({endMs:Int64} - 1 - ts, 300000) AS slot,
           count() AS volume,
           countIf(status = 429) AS rejected,
           countIf(status >= 500) AS failed
    FROM request_events FINAL
    WHERE tenant_id = {tenant:UUID} AND key_id IS NOT NULL
      AND ts >= {endMs:Int64} - 3900000 AND ts < {endMs:Int64}
    GROUP BY key_id, slot
), totals AS (
    SELECT key_id,
           sumIf(volume, slot = 0) AS calls,
           sumIf(rejected, slot = 0) AS limited,
           sumIf(failed, slot = 0) AS errors,
           sumIf(volume, slot > 0) / 12.0 AS baseline,
           sumIf(toFloat64(volume) * volume, slot > 0) / 12.0 AS mean_square
    FROM buckets GROUP BY key_id
)
SELECT key_id, calls, limited, errors, round(baseline, 2) AS average,
       round(sqrt(greatest(0., mean_square - baseline * baseline)), 2) AS deviation
FROM totals
WHERE calls >= {minimum:UInt32}
  AND calls >= {factor:UInt8} * baseline
  AND calls > baseline + 3 * sqrt(greatest(0., mean_square - baseline * baseline))
ORDER BY calls DESC, key_id LIMIT 50
FORMAT JSON
