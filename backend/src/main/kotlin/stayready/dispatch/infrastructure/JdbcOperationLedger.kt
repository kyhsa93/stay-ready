package stayready.dispatch.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchWork
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.OperationRecovery
import stayready.dispatch.application.Outcome
import stayready.dispatch.application.command.ScheduledOperationLock
import stayready.dispatch.domain.OperationBasis
import stayready.dispatch.domain.RecoveryPolicy
import stayready.platform.application.Transactions
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcOperationLedger(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
    private val history: ReservationHistory? = null,
) : OperationLedger,
    OperationRecovery,
    ScheduledOperationLock {
    override fun lockKeys(
        property: String,
        reservation: String,
    ) = jdbc
        .queryForList(
            "SELECT operation_key FROM operation WHERE property_id=? AND reservation_id=? AND status='scheduled' FOR UPDATE",
            String::class.java,
            property,
            reservation,
        ).requireNoNulls()

    private fun basis(
        property: String,
        reservation: String,
    ) = jdbc
        .query(
            "SELECT reservation_version,assignment_version,room_id,check_generation,reservation_status FROM arrival " +
                "WHERE property_id=? AND reservation_id=? FOR UPDATE",
            { rs, _ ->
                OperationBasis(rs.getLong(1), rs.getObject(2) as Long?, rs.getString(3), rs.getLong(4), rs.getString(5) == "cancelled")
            },
            property,
            reservation,
        ).singleOrNull()

    private fun OperationBasis.accepts(c: Command) = permits(c.kind, c.basis, c.target, c.generation)

    override fun schedule(
        command: Command,
        now: Instant,
    ): String? =
        with(command) {
            tx
                .withArrivalLock(property, reservation) {
                    val previous =
                        jdbc
                            .queryForList(
                                "SELECT operation_key FROM operation WHERE property_id=? AND reservation_id=? AND kind=? " +
                                    "AND basis_version=? AND target_ref=? FOR UPDATE",
                                String::class.java,
                                property,
                                reservation,
                                kind,
                                basis,
                                target,
                            ).singleOrNull()
                    if (previous != null) {
                        refreshGeneration(previous, command, now)
                        return@withArrivalLock listOf(previous)
                    }
                    if (this@JdbcOperationLedger.basis(property, reservation)?.accepts(command) != true) return@withArrivalLock emptyList()
                    val key = UUID.randomUUID().toString()
                    val at = Timestamp.from(now)
                    jdbc.update(
                        "INSERT INTO operation(operation_key,property_id,reservation_id,change_id,kind,basis_version,target_ref," +
                            "request_json,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,JSON_SET(CAST(? AS JSON)," +
                            "'$._checkGeneration',?),'scheduled',?,?)",
                        key,
                        property,
                        reservation,
                        changeId,
                        kind,
                        basis,
                        target,
                        json,
                        generation,
                        at,
                        at,
                    )
                    insertAttempt(key, 0, at)
                    log(key, command, now, "scheduled")
                    listOf(key)
                }?.singleOrNull()
        }

    private fun refreshGeneration(
        key: String,
        command: Command,
        now: Instant,
    ) {
        val generation = command.generation ?: return
        if (basis(command.property, command.reservation)?.accepts(command) != true) return
        val at = Timestamp.from(now)
        val attached =
            command.kind == "guest-notice" && command.changeId != null &&
                jdbc.update(
                    "UPDATE operation SET change_id=?,request_json=JSON_INSERT(request_json,'$._checkGeneration',?) " +
                        "WHERE operation_key=? AND change_id IS NULL AND JSON_REMOVE(request_json,'$._checkGeneration')=CAST(? AS JSON)",
                    command.changeId,
                    generation,
                    key,
                    command.json,
                ) == 1
        val refreshed =
            jdbc.update(
                "UPDATE operation SET request_json=JSON_SET(request_json,'$._checkGeneration',?) " +
                    "WHERE operation_key=? AND status IN ('transient-failure','in-flight','unknown') " +
                    "AND JSON_TYPE(JSON_EXTRACT(request_json,'$._checkGeneration'))='INTEGER' " +
                    "AND CAST(JSON_UNQUOTE(JSON_EXTRACT(request_json,'$._checkGeneration')) AS SIGNED)<?",
                generation,
                key,
                generation,
            )
        if (refreshed != 0) return
        val refreshedSchedule =
            jdbc.update(
                "UPDATE operation o JOIN operation_attempt a ON a.operation_key=o.operation_key " +
                    "SET o.status='scheduled',o.updated_at=?,o.request_json=JSON_SET(" +
                    "CAST(IF(a.attempt_no=0,?,CAST(o.request_json AS CHAR)) AS JSON),'$._checkGeneration',?), " +
                    "o.change_id=IF(a.attempt_no=0,?,o.change_id),a.status='scheduled'," +
                    "a.scheduled_at=IF(a.attempt_no=0,?,a.scheduled_at),a.finished_at=NULL,a.reason_code=NULL " +
                    "WHERE o.operation_key=? AND o.status IN ('scheduled','cancelled') AND a.status IN ('scheduled','cancelled') " +
                    "AND a.handed_off_at IS NULL " +
                    "AND JSON_TYPE(JSON_EXTRACT(o.request_json,'$._checkGeneration'))='INTEGER' " +
                    "AND (CAST(JSON_UNQUOTE(JSON_EXTRACT(o.request_json,'$._checkGeneration')) AS SIGNED)<? " +
                    "OR (? AND o.status='cancelled'))",
                at,
                command.json,
                generation,
                command.changeId,
                at,
                key,
                generation,
                attached,
            )
        if (refreshedSchedule != 0) log(key, requireNotNull(lock(key)).attempt.command, now, "scheduled")
    }

    private fun log(
        key: String,
        command: Command,
        now: Instant,
        status: String,
        reason: String? = null,
        eligible: Boolean = true,
    ) {
        val writer = history ?: return
        val event = HistoryEntry(command.property, command.reservation, now, command.kind, status, reason, command.changeId, key)
        if (!writer.record(event) || !eligible || status !in setOf("unknown", "transient-failure", "permanent-failure")) return
        val held =
            when (command.kind) {
                "assignment-change", "access-revocation" -> "access-grant"
                "access-grant" -> "guest-notice"
                "guest-notice" -> "recheck"
                else -> return
            }
        writer.record(event.copy(kind = held, result = "blocked", reason = reason ?: status))
    }

    private fun insertAttempt(
        key: String,
        number: Long,
        at: Timestamp,
    ) = jdbc.update(
        "INSERT INTO operation_attempt(operation_key,attempt_no,status,scheduled_at) VALUES (?,?,'scheduled',?)",
        key,
        number,
        at,
    )

    private data class Locked(
        val attempt: Attempt,
        val status: String,
        val basis: OperationBasis,
        val scheduled: Instant,
        val updated: Instant,
        val reason: String?,
    )

    private fun lock(key: String): Locked? {
        val (p, r, changeId) =
            jdbc
                .query(
                    "SELECT property_id,reservation_id,IF(kind IN ('assignment-change','access-grant','guest-notice'),change_id,NULL) " +
                        "FROM operation WHERE operation_key=?",
                    { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getString(3)) },
                    key,
                ).singleOrNull() ?: return null
        val state = basis(p, r) ?: return null
        if (changeId != null) {
            jdbc.queryForList(
                "SELECT change_id FROM change_case WHERE property_id=? AND reservation_id=? AND change_id=? FOR UPDATE",
                String::class.java,
                p,
                r,
                changeId,
            )
        }
        val command =
            jdbc
                .query(
                    "SELECT kind,basis_version,target_ref,JSON_REMOVE(request_json,'$._checkGeneration'),change_id," +
                        "JSON_UNQUOTE(JSON_EXTRACT(request_json,'$._checkGeneration')) FROM operation WHERE operation_key=? FOR UPDATE",
                    { rs, _ ->
                        Command(
                            p,
                            r,
                            rs.getString(1),
                            rs.getLong(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            rs
                                .getString(6)
                                ?.toLongOrNull(),
                        )
                    },
                    key,
                ).single()
        return jdbc
            .query(
                "SELECT a.attempt_no,a.status,a.scheduled_at,o.updated_at,a.reason_code " +
                    "FROM operation_attempt a JOIN operation o USING(operation_key) WHERE operation_key=? " +
                    "ORDER BY a.attempt_no DESC LIMIT 1 FOR UPDATE",
                { rs, _ ->
                    Locked(
                        Attempt(key, rs.getLong(1), command),
                        rs.getString(2),
                        state,
                        rs.getTimestamp(3).toInstant(),
                        rs.getTimestamp(4).toInstant(),
                        rs.getString(5),
                    )
                },
                key,
            ).singleOrNull()
    }

    override fun active(key: String): Attempt? =
        tx
            .write {
                val row = lock(key)
                if (row != null && row.status in setOf("in-flight", "unknown")) listOf(row.attempt) else emptyList()
            }.singleOrNull()

    override fun handoff(
        key: String,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt? {
        check(!TransactionSynchronizationManager.isActualTransactionActive())
        return tx
            .write {
                val row = lock(key)
                if (row == null || row.status != "scheduled" || row.scheduled > now) return@write emptyList<Attempt>()
                listOfNotNull(send(row, now, eligible))
            }.singleOrNull()
    }

    private fun send(
        row: Locked,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt? {
        val key = row.attempt.key
        val command = row.attempt.command
        val allowed = row.basis.accepts(command) && eligible(command)
        val status = if (allowed) "in-flight" else "cancelled"
        val at = Timestamp.from(now)
        jdbc.update(
            "UPDATE operation_attempt SET status=?,handed_off_at=COALESCE(handed_off_at,?),finished_at=?,reason_code=NULL " +
                "WHERE operation_key=? AND attempt_no=?",
            status,
            if (allowed) at else null,
            if (allowed) null else at,
            key,
            row.attempt.number,
        )
        update(key, status, at)
        log(key, command, now, status, if (allowed) null else "ineligible")
        return row.attempt.takeIf { allowed }
    }

    override fun candidates() =
        jdbc
            .queryForList(
                "SELECT operation_key FROM operation WHERE status IN (" +
                    "'in-flight','unknown','transient-failure','scheduled') " +
                    "ORDER BY updated_at,operation_key",
                String::class.java,
            ).requireNoNulls()

    private fun Locked.due(now: Instant) = RecoveryPolicy.due(status, attempt.number, reason, scheduled, updated, now)

    override fun claim(
        key: String,
        prepare: (Attempt) -> Boolean,
        currentTime: () -> Instant,
        eligible: (Command) -> Boolean,
    ): DispatchWork? {
        check(!TransactionSynchronizationManager.isActualTransactionActive())
        val original = tx.write { listOfNotNull(lock(key)) }.singleOrNull() ?: return null
        with(original) {
            if (!due(currentTime())) return null
            if (status == "scheduled" || status == "transient-failure") {
                val next = if (status == "scheduled") attempt else attempt.copy(number = attempt.number + 1)
                if (!prepare(next)) return null
            }
        }
        return tx
            .write {
                val row = lock(key) ?: return@write emptyList<DispatchWork>()
                if (row != original) return@write emptyList()
                val now = currentTime()
                if (!row.due(now)) return@write emptyList()
                val at = now.truncatedTo(ChronoUnit.MICROS)
                if (row.status == "unknown" || row.status == "in-flight") {
                    jdbc.update(
                        "UPDATE operation_attempt SET status='unknown',reason_code='checking' WHERE operation_key=? AND attempt_no=?",
                        key,
                        row.attempt.number,
                    )
                    update(key, "unknown", Timestamp.from(at))
                    return@write listOf(DispatchWork(row.attempt, true, at))
                }
                val scheduled =
                    if (row.status == "transient-failure") {
                        if (!retry(key, now)) return@write emptyList()
                        requireNotNull(lock(key))
                    } else {
                        row
                    }
                val attempt = send(scheduled, at, eligible) ?: return@write emptyList()
                listOf(DispatchWork(attempt, false, at))
            }.singleOrNull()
    }

    override fun resubmit(
        work: DispatchWork,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt? {
        check(!TransactionSynchronizationManager.isActualTransactionActive())
        return tx
            .write {
                val row = lock(work.attempt.key) ?: return@write emptyList<Attempt>()
                if (!work.lookup || row.status != "unknown" || row.reason != "checking" || row.updated != work.claimedAt ||
                    row.attempt.number != work.attempt.number
                ) {
                    return@write emptyList()
                }
                if (!row.basis.cancelled && !row.basis.accepts(row.attempt.command)) return@write emptyList()
                listOfNotNull(send(row, now, eligible))
            }.singleOrNull()
    }

    private fun update(
        key: String,
        status: String,
        at: Timestamp,
    ) = jdbc.update(
        "UPDATE operation SET status=?,updated_at=? WHERE operation_key=?",
        status,
        at,
        key,
    )

    override fun record(
        key: String,
        number: Long,
        outcome: Outcome,
        now: Instant,
    ): Boolean =
        tx.write {
            val row = lock(key) ?: return@write false
            if (row.attempt.number != number || row.status !in setOf("in-flight", "unknown")) return@write false
            val status = outcome.status
            require(status in setOf("in-flight", "unknown", "succeeded", "transient-failure", "permanent-failure"))
            val at = Timestamp.from(now)
            jdbc.update(
                "UPDATE operation_attempt SET status=?,finished_at=?,reason_code=? WHERE operation_key=? AND attempt_no=?",
                status,
                if (status == "unknown" || status == "in-flight") null else at,
                outcome.reason,
                key,
                number,
            )
            jdbc
                .update(
                    "UPDATE operation SET status=?,result_json=?,updated_at=? WHERE operation_key=?",
                    status,
                    outcome.resultJson,
                    at,
                    key,
                )
            val eligible = row.basis.accepts(row.attempt.command)
            log(key, row.attempt.command, now, status, outcome.reason, eligible)
            eligible
        }

    override fun cancelScheduled(
        property: String,
        reservation: String,
        now: Instant,
    ): Int =
        tx.withArrivalLock(property, reservation) {
            val at = Timestamp.from(now)
            jdbc.update(
                "UPDATE operation o JOIN operation_attempt a ON o.operation_key=a.operation_key SET " +
                    "a.status='cancelled',a.finished_at=? " +
                    "WHERE o.property_id=? AND o.reservation_id=? AND o.status='scheduled' AND a.status='scheduled'",
                at,
                property,
                reservation,
            )
            jdbc.update(
                "UPDATE operation SET status='cancelled',updated_at=? WHERE property_id=? AND reservation_id=? AND status='scheduled'",
                at,
                property,
                reservation,
            )
        } ?: 0

    override fun retry(
        key: String,
        now: Instant,
    ): Boolean =
        tx.write {
            val row = lock(key) ?: return@write false
            if (row.status != "transient-failure" || !row.basis.accepts(row.attempt.command)) return@write false
            if (!row.due(now)) return@write false
            insertAttempt(key, row.attempt.number + 1, Timestamp.from(now))
            update(key, "scheduled", Timestamp.from(now))
            log(key, row.attempt.command, now, "scheduled")
            true
        }
}
