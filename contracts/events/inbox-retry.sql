CREATE TABLE subscriber_retry (
    subscriber VARCHAR(128) NOT NULL,
    producer VARCHAR(128) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    attempts INT NOT NULL,
    next_attempt_at DATETIME(6),
    quarantined_at DATETIME(6),
    PRIMARY KEY (subscriber, producer, event_id),
    CHECK ((attempts IN (1, 2) AND next_attempt_at IS NOT NULL AND quarantined_at IS NULL)
        OR (attempts = 3 AND next_attempt_at IS NULL AND quarantined_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
