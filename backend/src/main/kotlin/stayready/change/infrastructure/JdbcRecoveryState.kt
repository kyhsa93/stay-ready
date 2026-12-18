package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.RecoveryPlan
import stayready.change.application.command.RecoveryState
import stayready.change.domain.GrantReview
import java.sql.Timestamp
import java.time.Instant
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcRecoveryState(
    private val jdbc: JdbcTemplate,
) : RecoveryState {
    override fun current(
        property: String,
        reservation: String,
        at: Instant,
    ): RecoveryPlan? {
        val plans =
            jdbc
                .query(
                    """
                    SELECT c.change_id,a.room_id,a.assignment_version,a.check_generation,a.reservation_version,
                        a.check_in_date,a.check_out_date,p.time_zone,c.stage,c.last_applied_generation,h.status
                    FROM arrival a JOIN property p USING(property_id)
                    JOIN change_case c USING(property_id,reservation_id)
                    JOIN readiness_problem f USING(property_id,reservation_id,problem_id)
                    JOIN readiness_check r USING(property_id,reservation_id)
                    JOIN condition_observation o USING(check_id)
                    JOIN condition_observation h ON h.check_id=r.check_id AND h.condition_kind='housekeeping'
                    WHERE a.property_id=? AND a.reservation_id=? AND a.reservation_status='confirmed'
                    AND a.room_id=c.original_room_id AND a.assignment_version=r.assignment_version
                    AND r.generation=a.check_generation AND r.status='completed'
                    AND o.condition_kind='assignment' AND o.status='met' AND o.last_confirmed_at>? AND o.last_confirmed_at<=?
                    AND f.reason_code IN ('out-of-service','fault') AND c.confirmed_assignment_version IS NULL
                    AND NOT EXISTS (SELECT 1 FROM room_proposal s WHERE s.change_id=c.change_id AND s.status='approved')
                    AND (c.stage='review' OR (c.stage='blocked' AND c.blocked_reason IN ('no-eligible-room','candidate-source-unknown'))
                        OR (c.stage='cancelled' AND c.last_applied_generation>0 AND EXISTS (
                            SELECT 1 FROM operation b WHERE b.property_id=a.property_id AND b.reservation_id=a.reservation_id
                            AND b.change_id=c.change_id AND b.kind='access-revocation' AND b.basis_version=a.assignment_version)))
                    ORDER BY c.created_at DESC,c.change_id DESC
                    """.trimIndent(),
                    { rs, _ ->
                        RecoveryPlan(
                            GrantReview(property, reservation, rs.getString(1), rs.getString(2), rs.getLong(3), false, rs.getLong(4)),
                            rs.getLong(5),
                            rs.getDate(6).toLocalDate(),
                            rs.getDate(7).toLocalDate(),
                            ZoneId.of(rs.getString(8)),
                            rs.getString(9) == "cancelled" && rs.getLong(10) > 0,
                            rs.getString(11) == "met",
                            emptyMap(),
                        )
                    },
                    property,
                    reservation,
                    Timestamp.from(at.minusSeconds(120)),
                    Timestamp.from(at),
                )
        val plan = plans.firstOrNull() ?: return null
        if (at.atZone(plan.zone).toLocalDate() != plan.start) return null
        val open = plans.filterNot { it.recovered }.map { it.review.changeId }.toSet()
        if (open.isNotEmpty()) return plan.copy(openChanges = open, recovered = false)
        val revoked =
            jdbc
                .query(
                    "SELECT target_ref,status FROM operation WHERE property_id=? AND reservation_id=? AND change_id=? " +
                        "AND kind='access-revocation' AND basis_version=? AND JSON_VALUE(request_json,'$.roomId')=?",
                    { rs, _ -> rs.getString(1) to rs.getString(2) },
                    property,
                    reservation,
                    plan.review.changeId,
                    plan.review.version,
                    plan.review.room,
                ).toMap()
        return plan.copy(revocations = revoked)
    }
}
