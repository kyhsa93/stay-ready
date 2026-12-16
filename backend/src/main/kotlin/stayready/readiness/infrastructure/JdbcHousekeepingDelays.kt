package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.HousekeepingDelays
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcHousekeepingDelays(
    private val jdbc: JdbcTemplate,
) : HousekeepingDelays {
    override fun resolve(
        ticket: CheckTicket,
        at: Instant,
        exceptVersion: Long?,
    ) {
        jdbc.update(
            "UPDATE readiness_problem SET closed_at=? WHERE property_id=? AND reservation_id=? AND closed_at IS NULL " +
                "AND reason_code='housekeeping-delay' AND NOT (target_key <=> ?)",
            Timestamp.from(at),
            ticket.property,
            ticket.reservation,
            exceptVersion?.toString(),
        )
    }

    override fun open(
        ticket: CheckTicket,
        version: Long,
        at: Instant,
    ): String {
        val existing =
            jdbc
                .queryForList(
                    "SELECT problem_id FROM readiness_problem WHERE property_id=? AND reservation_id=? AND closed_at IS NULL " +
                        "AND target_key=? AND reason_code='housekeeping-delay' FOR UPDATE",
                    String::class.java,
                    ticket.property,
                    ticket.reservation,
                    version.toString(),
                ).singleOrNull()
        if (existing != null) return existing
        val id = UUID.randomUUID().toString()
        jdbc.update(
            "INSERT INTO readiness_problem(problem_id,property_id,reservation_id,target_key,reason_code,opened_at) " +
                "VALUES(?,?,?,?,'housekeeping-delay',?)",
            id,
            ticket.property,
            ticket.reservation,
            version.toString(),
            Timestamp.from(at),
        )
        return id
    }

    override fun published(key: String) =
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM event_outbox WHERE producer='readiness' AND event_id=? AND event_type='HousekeepingAlertBecameDue')",
            Boolean::class.java,
            key,
        ) == true

    override fun current(
        property: String,
        reservation: String,
        problem: String,
        room: String,
        priority: String,
    ) = jdbc.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM readiness_problem p JOIN arrival a USING(property_id,reservation_id) " +
            "WHERE p.property_id=? AND p.reservation_id=? AND p.problem_id=? AND p.closed_at IS NULL " +
            "AND p.reason_code='housekeeping-delay' AND a.room_id=? AND a.priority=? AND a.reservation_status='confirmed')",
        Boolean::class.java,
        property,
        reservation,
        problem,
        room,
        priority,
    ) == true
}
