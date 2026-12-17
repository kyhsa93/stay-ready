package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.ProposalBasis
import stayready.change.application.command.ProposalState
import stayready.change.domain.StayRequest
import stayready.shared.arrival.application.BusinessDay
import java.sql.Timestamp
import java.time.Instant

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcProposalState(
    private val jdbc: JdbcTemplate,
) : ProposalState {
    override fun reviews(at: Instant) = select(at, null)

    override fun lock(
        basis: ProposalBasis,
        at: Instant,
    ) = select(at, basis.changeId).singleOrNull() == basis

    private fun select(
        at: Instant,
        id: String?,
    ): List<ProposalBasis> {
        val filter = if (id == null) "ORDER BY c.created_at,c.change_id" else "AND c.change_id=? FOR UPDATE OF c"
        val args = listOfNotNull<Any>(Timestamp.from(at.minusSeconds(120)), Timestamp.from(at), id)
        return jdbc
            .query(
                "SELECT c.change_id,a.reservation_id,a.reservation_version,a.row_version,c.row_version,a.property_id," +
                    "a.required_room_grade,a.check_in_date,a.check_out_date,a.room_id,c.blocked_reason,p.time_zone," +
                    "EXISTS(SELECT 1 FROM room_proposal s WHERE s.change_id=c.change_id AND s.status='pending') " +
                    "FROM change_case c JOIN arrival a USING(property_id,reservation_id) JOIN property p USING(property_id) " +
                    "JOIN readiness_problem f USING(property_id,reservation_id,problem_id) " +
                    "JOIN readiness_check r USING(property_id,reservation_id) JOIN condition_observation o USING(check_id) " +
                    "WHERE (c.stage='review' OR (c.stage='blocked' AND " +
                    "c.blocked_reason IN ('no-eligible-room','candidate-source-unknown'))) " +
                    "AND a.reservation_status='confirmed' AND a.room_id <=> c.original_room_id AND f.closed_at IS NULL " +
                    "AND r.generation=a.check_generation AND r.status='completed' AND o.condition_kind='assignment' AND o.status='unmet' " +
                    "AND (f.reason_code=o.reason_code OR (f.reason_code='fault' AND o.reason_code='out-of-service')) " +
                    "AND o.last_confirmed_at>? AND o.last_confirmed_at<=? " +
                    "AND NOT EXISTS(SELECT 1 FROM room_proposal s WHERE s.change_id=c.change_id AND s.status='approved') " + filter,
                { rs, _ ->
                    val day = BusinessDay.at(at, rs.getString(12)).date
                    if (day != rs.getDate(8).toLocalDate()) {
                        null
                    } else {
                        ProposalBasis(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getLong(3),
                            rs.getLong(4),
                            rs.getLong(5),
                            StayRequest(rs.getString(6), rs.getString(7), day, rs.getDate(9).toLocalDate(), rs.getString(10)),
                            rs.getString(11),
                            rs.getBoolean(13),
                        )
                    }
                },
                *args.toTypedArray(),
            ).filterNotNull()
    }
}
