WITH subscribers AS (
    SELECT 'readiness' AS subscriber
    UNION ALL SELECT 'room-change'
),
pending_inbox AS (
    SELECT s.subscriber, i.received_at, t.attempts, t.quarantined_at
    FROM subscribers s
    JOIN event_inbox i ON i.producer <> s.subscriber
    LEFT JOIN subscriber_retry t
        ON t.subscriber = s.subscriber COLLATE utf8mb4_0900_bin
        AND t.producer = i.producer COLLATE utf8mb4_0900_bin
        AND t.event_id = i.event_id COLLATE utf8mb4_0900_bin
    WHERE NOT EXISTS (
        SELECT 1 FROM subscriber_receipt r
        WHERE r.subscriber = s.subscriber
          AND r.producer = i.producer AND r.event_id = i.event_id
    )
)
SELECT 'outbox' AS job, 'all' AS subscriber,
       COUNT(*) AS pending,
       COALESCE(GREATEST(0, TIMESTAMPDIFF(SECOND, MIN(created_at), COALESCE(@observed_at, UTC_TIMESTAMP(6)))), 0) AS oldest_seconds,
       COALESCE(SUM(delivery_attempts), 0) AS failures,
       COUNT(CASE WHEN delivery_attempts > 0 AND quarantine_reason IS NULL THEN 1 END) AS retrying,
       COUNT(quarantine_reason) AS quarantined
FROM event_outbox
WHERE producer IN ('readiness', 'room-change') AND delivered_at IS NULL
UNION ALL
SELECT 'inbox', s.subscriber,
       COUNT(p.received_at),
       COALESCE(GREATEST(0, TIMESTAMPDIFF(SECOND, MIN(p.received_at), COALESCE(@observed_at, UTC_TIMESTAMP(6)))), 0),
       COALESCE(SUM(p.attempts), 0),
       COUNT(CASE WHEN p.attempts > 0 AND p.quarantined_at IS NULL THEN 1 END),
       COUNT(p.quarantined_at)
FROM subscribers s
LEFT JOIN pending_inbox p ON p.subscriber = s.subscriber
GROUP BY s.subscriber;
