package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.ChangeIntakeStore
import stayready.change.application.ChangeRequest
import stayready.change.application.FaultRevocation
import java.sql.Timestamp
import java.time.Instant

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcChangeIntake(
    private val jdbc: JdbcTemplate,
) : ChangeIntakeStore {
    override fun open(
        request: ChangeRequest,
        changeId: String,
        at: Instant,
    ): Boolean {
        val now = Timestamp.from(at)
        return jdbc.update(
            "INSERT INTO change_case(change_id,property_id,reservation_id,problem_id,original_room_id,stage,created_at,updated_at) " +
                "SELECT ?,a.property_id,a.reservation_id,p.problem_id,a.room_id,'review',?,? " +
                "FROM arrival a JOIN readiness_problem p USING(property_id,reservation_id) " +
                "JOIN readiness_check c USING(property_id,reservation_id) JOIN condition_observation o USING(check_id) " +
                "LEFT JOIN change_case prior ON prior.problem_id=p.problem_id " +
                "WHERE a.property_id=? AND a.reservation_id=? AND a.reservation_version=? AND a.reservation_status='confirmed' " +
                "AND a.room_id <=> ? AND p.problem_id=? AND p.reason_code=? AND p.closed_at IS NULL AND prior.change_id IS NULL " +
                "AND c.generation=a.check_generation AND c.status='completed' AND o.condition_kind='assignment' " +
                "AND o.status='unmet' AND o.reason_code=p.reason_code AND o.last_confirmed_at>? AND o.last_confirmed_at<=?",
            changeId,
            now,
            now,
            request.property,
            request.reservation,
            request.version,
            request.room,
            request.problemId,
            request.reason,
            Timestamp.from(at.minusSeconds(120)),
            now,
        ) == 1
    }

    override fun preApprovalRevocations(at: Instant) =
        jdbc.query(
            "SELECT a.property_id,a.reservation_id,c.change_id,a.room_id,a.assignment_version FROM change_case c " +
                "JOIN readiness_problem p USING(property_id,reservation_id,problem_id) JOIN arrival a USING(property_id,reservation_id) " +
                "JOIN readiness_check r USING(property_id,reservation_id) JOIN condition_observation o USING(check_id) " +
                "JOIN condition_observation f ON f.check_id=r.check_id AND f.condition_kind='assignment' " +
                "WHERE c.stage IN ('review','blocked') AND c.original_room_id=a.room_id AND a.assignment_version IS NOT NULL " +
                "AND a.reservation_status='confirmed' AND p.reason_code IN ('out-of-service','fault') AND p.closed_at IS NULL " +
                "AND r.generation=a.check_generation AND r.status='completed' AND o.condition_kind='notice' AND o.status='met' " +
                "AND f.status='unmet' AND f.reason_code='out-of-service' " +
                "AND LEAST(f.last_confirmed_at,o.last_confirmed_at)>? AND GREATEST(f.last_confirmed_at,o.last_confirmed_at)<=? " +
                "ORDER BY c.created_at,c.change_id",
            { rs, _ -> FaultRevocation(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)) },
            Timestamp.from(at.minusSeconds(120)),
            Timestamp.from(at),
        )
}
