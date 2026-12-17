DROP VIEW IF EXISTS subscriber_pending_ready;
CREATE TABLE IF NOT EXISTS subscriber_pending (
    subscriber VARCHAR(128) NOT NULL,
    producer VARCHAR(128) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    PRIMARY KEY (subscriber, producer, event_id),
    INDEX pending_order (subscriber, received_at, producer, event_id),
    FOREIGN KEY (producer, event_id) REFERENCES event_inbox(producer, event_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

DROP TRIGGER IF EXISTS enqueue_inbox;
CREATE TRIGGER enqueue_inbox AFTER INSERT ON event_inbox FOR EACH ROW
    INSERT INTO subscriber_pending (subscriber, producer, event_id, received_at)
    SELECT s.id, NEW.producer, NEW.event_id, NEW.received_at
    FROM (SELECT 'readiness' AS id UNION ALL SELECT 'room-change') s
    WHERE s.id <> NEW.producer;

DROP TRIGGER IF EXISTS acknowledge_inbox;
CREATE TRIGGER acknowledge_inbox AFTER INSERT ON subscriber_receipt FOR EACH ROW
    DELETE FROM subscriber_pending
    WHERE subscriber=NEW.subscriber AND producer=NEW.producer AND event_id=NEW.event_id;

DROP TRIGGER IF EXISTS reopen_inbox;
CREATE TRIGGER reopen_inbox AFTER DELETE ON subscriber_receipt FOR EACH ROW
    INSERT INTO subscriber_pending (subscriber, producer, event_id, received_at)
    SELECT OLD.subscriber, producer, event_id, received_at FROM event_inbox
    WHERE producer=OLD.producer AND event_id=OLD.event_id AND producer<>OLD.subscriber;

START TRANSACTION;
DELETE FROM subscriber_pending;
INSERT INTO subscriber_pending (subscriber, producer, event_id, received_at)
SELECT s.id, i.producer, i.event_id, i.received_at
FROM event_inbox i
JOIN (SELECT 'readiness' AS id UNION ALL SELECT 'room-change') s ON i.producer<>s.id
WHERE NOT EXISTS (SELECT 1 FROM subscriber_receipt r
                  WHERE r.subscriber=s.id AND r.producer=i.producer AND r.event_id=i.event_id);
COMMIT;
CREATE VIEW subscriber_pending_ready AS SELECT subscriber, producer, event_id, received_at FROM subscriber_pending;
