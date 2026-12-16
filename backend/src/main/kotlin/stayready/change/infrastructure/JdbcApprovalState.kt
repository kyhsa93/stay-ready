package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.ApprovalState
import stayready.change.application.command.ApprovalTarget
import stayready.change.domain.StayRequest

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcApprovalState(
    private val jdbc: JdbcTemplate,
) : ApprovalState {
    override fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ) = jdbc
        .query(
            "SELECT a.reservation_id,q.room_id,q.expected_reservation_version,a.reservation_version,a.reservation_status," +
                "a.required_room_grade,a.check_in_date,a.check_out_date,a.room_id,p.time_zone,d.approved_at,q.status " +
                "FROM change_case c JOIN arrival a USING(property_id,reservation_id) JOIN property p USING(property_id) " +
                "JOIN room_proposal q USING(change_id) LEFT JOIN proposal_approval d USING(proposal_id) " +
                "WHERE c.property_id=? AND c.change_id=? AND q.proposal_id=?",
            { rs, _ ->
                ApprovalTarget(
                    rs.getString(1),
                    rs.getString(2),
                    rs.getLong(3),
                    rs.getLong(4),
                    rs.getString(5) == "cancelled",
                    StayRequest(property, rs.getString(6), rs.getDate(7).toLocalDate(), rs.getDate(8).toLocalDate(), rs.getString(9)),
                    rs.getString(10),
                    rs.getTimestamp(11)?.toInstant(),
                    rs.getString(12) == "pending",
                )
            },
            property,
            changeId,
            proposalId,
        ).singleOrNull()
}
