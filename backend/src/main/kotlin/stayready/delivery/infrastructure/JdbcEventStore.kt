package stayready.delivery.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.delivery.application.Receipt
import stayready.delivery.application.Subscriber
import stayready.platform.application.Transactions
import java.sql.Timestamp
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcEventStore(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
) : EventStore {
    override fun publish(
        event: Envelope,
        now: Instant,
        change: () -> Unit,
    ) {
        require(event.producer in setOf("readiness", "room-change"))
        tx.write {
            change()
            jdbc.update(
                "INSERT INTO event_outbox (producer,event_id,property_id,event_type,envelope_json,created_at,next_attempt_at) " +
                    "VALUES (?,?,?,?,?,?,?)",
                event.producer,
                event.eventId,
                event.propertyId,
                event.eventType,
                event.json,
                Timestamp.from(now),
                Timestamp.from(now),
            )
            Unit
        }
    }

    override fun receive(
        event: Envelope,
        now: Instant,
    ): Receipt =
        tx.write {
            try {
                jdbc.update(
                    "INSERT INTO event_inbox (producer,event_id,property_id,event_type,envelope_json,received_at) VALUES (?,?,?,?,?,?)",
                    event.producer,
                    event.eventId,
                    event.propertyId,
                    event.eventType,
                    event.json,
                    Timestamp.from(now),
                )
                Receipt.ACCEPTED
            } catch (_: DuplicateKeyException) {
                val equal =
                    jdbc.queryForObject(
                        "SELECT property_id=? AND event_type=? AND envelope_json=CAST(? " +
                            "AS JSON) FROM event_inbox WHERE producer=? AND event_id=? FOR SHARE",
                        Boolean::class.java,
                        event.propertyId,
                        event.eventType,
                        event.json,
                        event.producer,
                        event.eventId,
                    )
                if (equal == true) Receipt.REPLAY else Receipt.CONFLICT
            }
        }

    override fun relayNext(now: Instant): Boolean =
        tx.write {
            val event =
                next(
                    "SELECT * FROM event_outbox WHERE producer IN ('readiness','room-change') " +
                        "AND delivered_at IS NULL AND next_attempt_at<=? " +
                        "ORDER BY next_attempt_at,producer,event_id LIMIT 1 FOR UPDATE SKIP LOCKED",
                    Timestamp.from(now),
                ) ?: return@write false
            check(receive(event, now) != Receipt.CONFLICT)
            jdbc.update(
                "UPDATE event_outbox SET delivered_at=?, delivery_attempts=delivery_attempts+1 WHERE producer=? AND event_id=?",
                Timestamp.from(now),
                event.producer,
                event.eventId,
            )
            true
        }

    override fun consumeNext(
        subscriber: Subscriber,
        now: Instant,
        apply: (Envelope) -> Unit,
    ): Boolean =
        tx.write {
            val event =
                next(
                    "SELECT i.* FROM event_inbox i WHERE i.producer<>? AND NOT EXISTS " +
                        "(SELECT 1 FROM subscriber_receipt r WHERE r.subscriber=? AND r.producer=i.producer AND r.event_id=i.event_id) " +
                        "ORDER BY received_at,producer,event_id LIMIT 1 FOR UPDATE SKIP LOCKED",
                    subscriber.id,
                    subscriber.id,
                ) ?: return@write false
            jdbc.update(
                "INSERT INTO subscriber_receipt (subscriber,producer,event_id,processed_at) VALUES (?,?,?,?)",
                subscriber.id,
                event.producer,
                event.eventId,
                Timestamp.from(now),
            )
            apply(event)
            true
        }

    private fun next(
        sql: String,
        vararg args: Any,
    ) = jdbc
        .query(sql, { rs, _ ->
            Envelope(
                rs.getString("producer"),
                rs.getString("event_id"),
                rs.getString("property_id"),
                rs.getString("event_type"),
                rs.getString("envelope_json"),
            )
        }, *args)
        .singleOrNull()
}
