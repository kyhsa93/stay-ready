package stayready.delivery.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.delivery.application.ExternalInbox
import stayready.delivery.application.Subscriber
import stayready.delivery.application.command.ReceiveWebhookCommand
import stayready.delivery.application.event.HistoricalWebhookEvent
import stayready.delivery.application.query.PendingWebhookReadPort
import stayready.delivery.domain.Receipt
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventBus
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcEventStore(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
    private val commandBus: CommandBus,
    private val eventBus: EventBus,
) : EventStore,
    PendingWebhookReadPort,
    ExternalInbox {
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

    private data class Attempt(
        val event: Envelope,
        val attempts: Int,
        val reason: String?,
    )

    override fun relayNext(now: Instant): Boolean =
        relay(now, "quarantine_reason IS NULL AND next_attempt_at<=? ORDER BY next_attempt_at,producer,event_id", Timestamp.from(now))

    fun retryQuarantined(
        producer: String,
        eventId: String,
        now: Instant,
    ): Boolean = relay(now, "quarantine_reason IS NOT NULL AND producer=? AND event_id=?", producer, eventId)

    private fun relay(
        now: Instant,
        condition: String,
        vararg args: Any,
    ): Boolean {
        var selected: Attempt? = null
        try {
            return tx.write {
                val row =
                    jdbc
                        .query(
                            "SELECT * FROM event_outbox WHERE producer IN ('readiness','room-change') AND delivered_at IS NULL " +
                                "AND $condition LIMIT 1 FOR UPDATE SKIP LOCKED",
                            { rs, _ -> Attempt(envelope(rs), rs.getInt("delivery_attempts"), rs.getString("quarantine_reason")) },
                            *args,
                        ).singleOrNull() ?: return@write false
                selected = row
                val event = row.event
                val conflict = commandBus.execute(ReceiveWebhookCommand(event, now)) == Receipt.CONFLICT
                jdbc.update(
                    "UPDATE event_outbox SET delivered_at=?, quarantine_reason=?, delivery_attempts=delivery_attempts+1 " +
                        "WHERE producer=? AND event_id=?",
                    if (conflict) null else Timestamp.from(now),
                    if (conflict) "ID_CONFLICT" else null,
                    event.producer,
                    event.eventId,
                )
                !conflict
            }
        } catch (failure: RuntimeException) {
            val row = selected ?: throw failure
            if (failure !is DataAccessException && failure !is TransactionException &&
                !(failure is ApiFailure && failure.status == 503)
            ) {
                throw failure
            }
            recordFailure(row, now)
            return false
        }
    }

    private fun recordFailure(
        row: Attempt,
        now: Instant,
    ) {
        val reason = row.reason ?: if (row.attempts >= 2) "RETRY_EXHAUSTED" else null
        tx.write {
            jdbc.update(
                "UPDATE event_outbox SET delivery_attempts=delivery_attempts+1, quarantine_reason=?, next_attempt_at=? " +
                    "WHERE producer=? AND event_id=? AND delivered_at IS NULL AND delivery_attempts=? AND quarantine_reason <=> ?",
                reason,
                Timestamp.from(if (reason == null) now.plusSeconds(row.attempts + 1L) else now),
                row.event.producer,
                row.event.eventId,
                row.attempts,
                row.reason,
            )
        }
    }

    override fun consumeReadiness(
        eventType: String,
        now: Instant,
        apply: (Envelope) -> Unit,
    ): Boolean = consumeNext(Subscriber.ROOM_CHANGE, now, eventType, apply)

    override fun consumeNext(
        subscriber: Subscriber,
        now: Instant,
        apply: (Envelope) -> Unit,
    ): Boolean = consumeNext(subscriber, now, null, apply)

    private val indexed by lazy {
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND " +
                "((table_name='subscriber_pending' AND table_type='BASE TABLE') OR " +
                "(table_name='subscriber_pending_ready' AND table_type='VIEW'))",
            Int::class.java,
        ) == 2
    }

    private val source: String
        get() =
            if (indexed) {
                "SELECT i.* FROM event_inbox i JOIN subscriber_pending p " +
                    "ON i.producer=p.producer AND i.event_id=p.event_id WHERE p.subscriber=? AND "
            } else {
                "SELECT i.* FROM event_inbox i WHERE "
            }

    private val position: String
        get() = if (indexed) "p.received_at,p.producer,p.event_id" else "i.received_at,i.producer,i.event_id"

    private fun subscriberFilter(subscriber: Subscriber) = if (indexed) arrayOf(subscriber.id) else emptyArray<String>()

    private fun consumeNext(
        subscriber: Subscriber,
        now: Instant,
        eventType: String?,
        apply: (Envelope) -> Unit,
    ): Boolean =
        consumeLocked(subscriber, now, {
            next(
                source + "i.producer<>? AND (? IS NULL OR (i.producer='readiness' AND i.event_type=?)) " +
                    eligible +
                    "ORDER BY $position LIMIT 1 FOR UPDATE OF i SKIP LOCKED",
                *subscriberFilter(subscriber),
                subscriber.id,
                eventType,
                eventType,
                subscriber.id,
                subscriber.id,
                Timestamp.from(now),
            )
        }, apply)

    private val eligible =
        "AND NOT EXISTS (SELECT 1 FROM subscriber_receipt r WHERE r.subscriber=? " +
            "AND r.producer=i.producer AND r.event_id=i.event_id) " +
            "AND NOT EXISTS (SELECT 1 FROM subscriber_retry t WHERE t.subscriber=? " +
            "AND t.producer=i.producer COLLATE utf8mb4_0900_bin AND t.event_id=i.event_id COLLATE utf8mb4_0900_bin " +
            "AND (t.quarantined_at IS NOT NULL OR t.next_attempt_at>?)) "

    private data class Retry(
        val attempts: Int,
        val due: Instant?,
    )

    private fun retryState(
        subscriber: Subscriber,
        event: Envelope,
        now: Instant,
    ): Retry? {
        val key = arrayOf(subscriber.id, event.producer, event.eventId)
        val where = "WHERE subscriber=? AND producer=? AND event_id=? FOR UPDATE"
        if (jdbc.queryForList("SELECT 1 FROM subscriber_receipt $where", *key).isNotEmpty()) return null
        val retry =
            jdbc
                .query(
                    "SELECT attempts,next_attempt_at FROM subscriber_retry $where",
                    { rs, _ -> Retry(rs.getInt(1), rs.getTimestamp(2)?.toInstant()) },
                    *key,
                ).singleOrNull() ?: return Retry(0, null)
        return retry.takeIf { it.due != null && it.due <= now }
    }

    private fun locked(event: Envelope) =
        next("SELECT * FROM event_inbox WHERE producer=? AND event_id=? FOR UPDATE", event.producer, event.eventId)

    private fun consumeLocked(
        subscriber: Subscriber,
        now: Instant,
        select: () -> Envelope?,
        apply: (Envelope) -> Unit,
    ): Boolean {
        var selected: Pair<Envelope, Retry>? = null
        try {
            return tx.write {
                val event = select() ?: return@write false
                val retry = retryState(subscriber, event, now) ?: return@write false
                record(subscriber, event, now)
                selected = event to retry
                apply(event)
                if (retry.attempts > 0) {
                    jdbc.update(
                        "DELETE FROM subscriber_retry WHERE subscriber=? AND producer=? AND event_id=?",
                        subscriber.id,
                        event.producer,
                        event.eventId,
                    )
                }
                true
            }
        } catch (failure: Exception) {
            val (event, retry) = selected ?: throw failure
            tx.write {
                if (locked(event) == event && retryState(subscriber, event, now) == retry) {
                    val attempts = retry.attempts + 1
                    jdbc.update(
                        "REPLACE INTO subscriber_retry (subscriber,producer,event_id,attempts,next_attempt_at,quarantined_at) " +
                            "VALUES (?,?,?,?,?,?)",
                        subscriber.id,
                        event.producer,
                        event.eventId,
                        attempts,
                        if (attempts < 3) Timestamp.from(now.plusSeconds(attempts.toLong())) else null,
                        if (attempts == 3) Timestamp.from(now) else null,
                    )
                }
                Unit
            }
            throw failure
        }
    }

    private fun record(
        subscriber: Subscriber,
        event: Envelope,
        now: Instant,
    ) {
        jdbc.update(
            "INSERT INTO subscriber_receipt (subscriber,producer,event_id,processed_at) VALUES (?,?,?,?)",
            subscriber.id,
            event.producer,
            event.eventId,
            Timestamp.from(now),
        )
    }

    override fun pending(
        subscriber: Subscriber,
        now: Instant,
        after: Envelope?,
    ): List<Envelope> {
        val sql =
            source + "i.producer IN ('pms','housekeeping','access','messaging') " + eligible
        val order = "ORDER BY $position LIMIT 100"
        val args = arrayOf<Any>(*subscriberFilter(subscriber), subscriber.id, subscriber.id, Timestamp.from(now))
        if (after == null) return events(sql + order, *args)
        val cursor =
            "AND ($position) > " +
                "(SELECT received_at,producer,event_id FROM event_inbox WHERE producer=? AND event_id=?) "
        return events(sql + cursor + order, *args, after.producer, after.eventId)
    }

    override fun consume(
        subscriber: Subscriber,
        event: Envelope,
        now: Instant,
        apply: (LocalDate) -> Unit,
    ): Boolean {
        lateinit var zone: String
        return consumeLocked(subscriber, now, {
            zone =
                requireNotNull(
                    jdbc.queryForObject(
                        "SELECT time_zone FROM property WHERE property_id=? FOR SHARE",
                        String::class.java,
                        event.propertyId,
                    ),
                )
            if (lockSource(event)) locked(event)?.takeIf { it == event } else null
        }) {
            if (!obsolete(subscriber, event)) {
                apply(BusinessDay.at(now, zone).date)
            } else if (subscriber == Subscriber.ROOM_CHANGE) {
                eventBus.publish(HistoricalWebhookEvent(event))
            }
        }
    }

    private fun lockSource(event: Envelope): Boolean {
        check(TransactionSynchronizationManager.isSynchronizationActive())
        val key =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT SHA2(JSON_ARRAY(DATABASE(), ?, ?, JSON_EXTRACT(?, '$.sourceId')), 256)",
                    String::class.java,
                    event.propertyId,
                    event.producer,
                    event.json,
                ),
            )
        if (jdbc.queryForObject("SELECT GET_LOCK(?, 0)", Int::class.java, key) != 1) return false
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    check(jdbc.queryForObject("SELECT RELEASE_LOCK(?)", Int::class.java, key) == 1)
                }
            },
        )
        return true
    }

    private fun obsolete(
        subscriber: Subscriber,
        event: Envelope,
    ): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM event_inbox i JOIN subscriber_receipt r USING(producer,event_id) " +
                "WHERE r.subscriber=? AND i.property_id=? AND i.producer=? " +
                "AND i.envelope_json->'$.sourceId'=JSON_EXTRACT(?,'$.sourceId') " +
                "AND JSON_TYPE(JSON_EXTRACT(?,'$.sourceVersion'))='INTEGER' " +
                "AND JSON_TYPE(i.envelope_json->'$.sourceVersion')='INTEGER' " +
                "AND i.envelope_json->'$.sourceVersion'>JSON_EXTRACT(?,'$.sourceVersion'))",
            Boolean::class.java,
            subscriber.id,
            event.propertyId,
            event.producer,
            event.json,
            event.json,
            event.json,
        ) == true

    private fun next(
        sql: String,
        vararg args: Any?,
    ) = events(sql, *args).singleOrNull()

    private fun events(
        sql: String,
        vararg args: Any?,
    ) = jdbc
        .query(sql, { rs, _ -> envelope(rs) }, *args)

    private fun envelope(rs: ResultSet) =
        Envelope(
            rs.getString("producer"),
            rs.getString("event_id"),
            rs.getString("property_id"),
            rs.getString("event_type"),
            rs.getString("envelope_json"),
        )
}
