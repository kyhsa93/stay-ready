package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.platform.application.BusinessDay
import stayready.platform.application.Transactions
import stayready.readiness.application.command.CheckStore
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.ExecuteCheckResult
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.event.CheckConcludedEvent
import stayready.readiness.domain.CheckBasis
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCheckStore(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
    private val events: ApplicationEventPublisher,
) : CheckStore {
    private fun current(
        property: String,
        reservation: String,
    ) = jdbc
        .query(
            "SELECT check_generation,reservation_version,assignment_version,reservation_status FROM arrival " +
                "WHERE property_id=? AND reservation_id=? FOR UPDATE",
            { rs, _ -> CheckBasis(rs.getLong(1), rs.getLong(2), rs.getObject(3) as Long?, rs.getString(4) == "cancelled") },
            property,
            reservation,
        ).singleOrNull()

    override fun start(
        request: StartCheckCommand,
        at: Instant,
    ): StartCheckResult =
        tx.write {
            val (property, reservation, trigger, key) = request
            val state = current(property, reservation) ?: return@write StartCheckResult.Ineligible
            val scheduledId =
                request.batchId?.let { batch ->
                    val source = "${property.length}:$property${reservation.length}:$reservation$batch"
                    val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
                    "scheduled-" +
                        java.util.HexFormat
                            .of()
                            .formatHex(digest)
                }
            if (scheduledId != null) {
                val existing =
                    jdbc
                        .queryForList(
                            "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND check_id=? FOR UPDATE",
                            String::class.java,
                            property,
                            reservation,
                            scheduledId,
                        ).singleOrNull()
                if (existing != null) return@write StartCheckResult.Replay(existing)
            }
            if (key != null) {
                val existing =
                    jdbc
                        .queryForList(
                            "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND request_key=? FOR UPDATE",
                            String::class.java,
                            property,
                            reservation,
                            key,
                        ).singleOrNull()
                if (existing != null) return@write StartCheckResult.Replay(existing)
            }
            if (state.cancelled) return@write StartCheckResult.Ineligible
            if (trigger == "manual" && !eligibleToday(property, reservation, at)) return@write StartCheckResult.Ineligible
            if (trigger == "final" &&
                !state.acceptsFinal(request.noticeId, request.assignmentVersion)
            ) {
                return@write StartCheckResult.Ineligible
            }
            StartCheckResult.Started(insert(request, state, at, scheduledId))
        }

    private fun eligibleToday(
        property: String,
        reservation: String,
        at: Instant,
    ): Boolean =
        jdbc
            .query(
                "SELECT a.check_in_date,p.time_zone FROM arrival a JOIN property p ON p.property_id=a.property_id " +
                    "WHERE a.property_id=? AND a.reservation_id=? AND a.readiness<>'excluded'",
                { rs, _ -> rs.getDate(1).toLocalDate() == BusinessDay.at(at, rs.getString(2)).date },
                property,
                reservation,
            ).singleOrNull() == true

    private fun insert(
        request: StartCheckCommand,
        state: CheckBasis,
        at: Instant,
        scheduledId: String? = null,
    ): CheckTicket {
        val id = scheduledId ?: UUID.randomUUID().toString()
        val next = state.generation + 1
        jdbc.update(
            "UPDATE arrival SET check_generation=?,row_version=row_version+1 WHERE property_id=? AND reservation_id=?",
            next,
            request.property,
            request.reservation,
        )
        jdbc.update(
            "INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,request_key," +
                "assignment_version,notice_id,requested_at,status) VALUES (?,?,?,?,?,?,?,?,?,'pending')",
            id,
            request.property,
            request.reservation,
            next,
            request.trigger,
            request.key,
            state.assignment,
            request.noticeId,
            Timestamp.from(at),
        )
        return CheckTicket(id, request.property, request.reservation, next, state.version, state.assignment)
    }

    override fun finish(
        ticket: CheckTicket,
        at: Instant,
        result: ExecuteCheckResult,
        saveObservationsAndEffects: () -> Unit,
    ): Boolean =
        tx.write {
            val (id, property, reservation, generation) = ticket
            val state = current(property, reservation) ?: return@write false
            val pending =
                jdbc
                    .queryForList(
                        "SELECT status FROM readiness_check WHERE check_id=? AND property_id=? " +
                            "AND reservation_id=? AND generation=? FOR UPDATE",
                        String::class.java,
                        id,
                        property,
                        reservation,
                        generation,
                    ).singleOrNull()
            if (pending != "pending") return@write false

            val current = state.matches(generation, ticket.reservationVersion, ticket.assignmentVersion)
            val conclusion =
                when (result) {
                    is ExecuteCheckResult.Failed -> state.conclude(current, null, result.code)
                    is ExecuteCheckResult.Verdict -> state.conclude(current, result.readiness, result.reason)
                }
            events.publishEvent(CheckConcludedEvent(property, reservation, at, conclusion.result, conclusion.reason))
            val now = Timestamp.from(at)
            when {
                state.cancelled -> {
                    jdbc.update(
                        "UPDATE readiness_check SET status='completed',verdict='excluded',finished_at=? WHERE check_id=?",
                        now,
                        id,
                    )
                }

                !current -> {
                    val replacement =
                        if (generation == state.generation) {
                            insert(StartCheckCommand(property, reservation, "event"), state, at).id
                        } else {
                            jdbc.queryForObject(
                                "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND generation=? FOR UPDATE",
                                String::class.java,
                                property,
                                reservation,
                                generation + 1,
                            )
                        }
                    jdbc.update(
                        "UPDATE readiness_check SET status='superseded',superseded_by=?,finished_at=? WHERE check_id=?",
                        replacement,
                        now,
                        id,
                    )
                }

                result is ExecuteCheckResult.Failed -> {
                    jdbc.update(
                        "UPDATE readiness_check SET status='failed',error_code=?,finished_at=? WHERE check_id=?",
                        result.code,
                        now,
                        id,
                    )
                }

                result is ExecuteCheckResult.Verdict -> {
                    jdbc.update(
                        "UPDATE arrival SET readiness=?,priority=?,last_checked_at=?," +
                            "row_version=row_version+1 WHERE property_id=? AND reservation_id=?",
                        result.readiness,
                        result.priority,
                        now,
                        property,
                        reservation,
                    )
                    jdbc.update(
                        "UPDATE readiness_check SET status='completed',verdict=?,finished_at=? WHERE check_id=?",
                        result.readiness,
                        now,
                        id,
                    )
                    saveObservationsAndEffects()
                    return@write true
                }
            }
            false
        }
}
