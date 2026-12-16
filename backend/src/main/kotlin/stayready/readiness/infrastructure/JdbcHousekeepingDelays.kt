package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.HousekeepingDelays

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcHousekeepingDelays(
    private val jdbc: JdbcTemplate,
) : HousekeepingDelays {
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
