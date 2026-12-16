package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.AssignmentState
import stayready.change.domain.AssignmentBasis

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcAssignmentState(
    private val jdbc: JdbcTemplate,
) : AssignmentState {
    override fun approved(
        property: String,
        reservation: String,
        changeId: String,
        proposalId: String,
    ) = jdbc
        .query(
            "SELECT a.reservation_version,a.assignment_version,a.room_id,a.reservation_status," +
                "a.check_in_date=q.check_in_date AND a.check_out_date=q.check_out_date " +
                "FROM arrival a JOIN change_case c USING(property_id,reservation_id) " +
                "JOIN room_proposal q USING(change_id) JOIN proposal_approval d USING(proposal_id) " +
                "WHERE c.property_id=? AND c.reservation_id=? AND c.change_id=? AND q.proposal_id=? AND q.status='approved'",
            { rs, _ ->
                AssignmentBasis(rs.getLong(1), rs.getObject(2) as Long?, rs.getString(3), rs.getString(4) == "cancelled", rs.getBoolean(5))
            },
            property,
            reservation,
            changeId,
            proposalId,
        ).singleOrNull()
}
