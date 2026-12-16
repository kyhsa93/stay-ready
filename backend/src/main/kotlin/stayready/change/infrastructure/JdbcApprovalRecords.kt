package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.query.ApprovalReadPort
import stayready.change.application.query.GetApprovalResult

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcApprovalRecords(
    private val jdbc: JdbcTemplate,
) : ApprovalReadPort {
    override fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ) = jdbc
        .query(
            "SELECT q.room_id,q.expected_reservation_version,d.approved_at " +
                "FROM change_case c JOIN room_proposal q USING(change_id) JOIN proposal_approval d USING(proposal_id) " +
                "WHERE c.property_id=? AND c.change_id=? AND q.proposal_id=?",
            { rs, _ -> GetApprovalResult(rs.getString(1), rs.getLong(2), rs.getTimestamp(3).toInstant()) },
            property,
            changeId,
            proposalId,
        ).singleOrNull()
}
