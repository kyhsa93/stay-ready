package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.ChangeIntakeState
import stayready.change.application.command.CreateRoomChangeCommand
import stayready.change.application.command.FaultRevocation
import java.sql.Timestamp
import java.time.Instant

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcChangeIntake(
    private val jdbc: JdbcTemplate,
) : ChangeIntakeState {
    override fun current(
        request: CreateRoomChangeCommand,
        at: Instant,
    ): Boolean {
        val now = Timestamp.from(at)
        return jdbc
            .queryForList(
                "SELECT 1 " +
                    "FROM arrival a JOIN readiness_problem p USING(property_id,reservation_id) " +
                    "JOIN readiness_check c USING(property_id,reservation_id) JOIN condition_observation o USING(check_id) " +
                    "WHERE a.property_id=? AND a.reservation_id=? AND a.reservation_version=? AND a.reservation_status='confirmed' " +
                    "AND a.room_id <=> ? AND p.problem_id=? AND p.reason_code=? AND p.closed_at IS NULL " +
                    "AND c.generation=a.check_generation AND c.status='completed' AND o.condition_kind='assignment' " +
                    "AND o.status='unmet' AND o.reason_code=p.reason_code AND o.last_confirmed_at>? AND o.last_confirmed_at<=? FOR UPDATE",
                Int::class.java,
                request.property,
                request.reservation,
                request.version,
                request.room,
                request.problemId,
                request.reason,
                Timestamp.from(at.minusSeconds(120)),
                now,
            ).isNotEmpty()
    }

    override fun preApprovalRevocations(
        at: Instant,
        after: String?,
        changeId: String?,
    ) = jdbc.query(
        "SELECT a.property_id,a.reservation_id,c.change_id,a.room_id,a.assignment_version,a.check_generation FROM change_case c " +
            "JOIN readiness_problem p USING(property_id,reservation_id,problem_id) JOIN arrival a USING(property_id,reservation_id) " +
            "JOIN readiness_check r USING(property_id,reservation_id) JOIN condition_observation o USING(check_id) " +
            "JOIN condition_observation f ON f.check_id=r.check_id AND f.condition_kind='assignment' " +
            "WHERE c.stage IN ('review','blocked','awaiting-confirmations') AND c.confirmed_assignment_version IS NULL " +
            "AND c.original_room_id=a.room_id AND a.assignment_version IS NOT NULL " +
            "AND a.reservation_status='confirmed' AND p.reason_code IN ('out-of-service','fault') AND p.closed_at IS NULL " +
            "AND r.generation=a.check_generation AND r.status='completed' AND o.condition_kind='notice' AND o.status='met' " +
            "AND f.status='unmet' AND f.reason_code='out-of-service' " +
            "AND LEAST(f.last_confirmed_at,o.last_confirmed_at)>? AND GREATEST(f.last_confirmed_at,o.last_confirmed_at)<=? " +
            "AND (? IS NULL OR c.change_id > ?) " +
            "AND (? IS NULL OR c.change_id = ?) ORDER BY c.change_id LIMIT 16",
        { rs, _ -> FaultRevocation(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getLong(6)) },
        Timestamp.from(at.minusSeconds(120)),
        Timestamp.from(at),
        after,
        after,
        changeId,
        changeId,
    )
}
