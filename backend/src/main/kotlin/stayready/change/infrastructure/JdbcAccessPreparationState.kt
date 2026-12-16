package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.AccessPreparation
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.PreparedAccess
import stayready.change.domain.GrantReview
import java.sql.ResultSet

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcAccessPreparationState(
    private val jdbc: JdbcTemplate,
) : AccessPreparationState {
    private val scope =
        "SELECT c.property_id,c.reservation_id,c.change_id,a.room_id,a.assignment_version,a.check_generation," +
            "a.check_in_date,a.check_out_date,c.stage,g.status,g.request_json->>'$._checkGeneration',g.result_json->>'$.grantId'," +
            "n.operation_key,n.status,n.request_json->>'$._checkGeneration',n.result_json->>'$.noticeId',n.change_id " +
            "FROM change_case c JOIN arrival a USING(property_id,reservation_id) JOIN room_proposal q USING(change_id) " +
            "JOIN proposal_approval d USING(proposal_id) " +
            "JOIN operation p ON p.property_id=c.property_id AND p.reservation_id=c.reservation_id AND p.change_id=c.change_id " +
            "AND p.kind='assignment-change' AND p.basis_version=q.expected_reservation_version AND p.target_ref=q.proposal_id " +
            "LEFT JOIN operation g ON g.property_id=a.property_id AND g.reservation_id=a.reservation_id AND g.kind='access-grant' " +
            "AND g.basis_version=a.assignment_version AND g.target_ref=a.room_id " +
            "LEFT JOIN operation n ON n.property_id=a.property_id AND n.reservation_id=a.reservation_id AND n.kind='guest-notice' " +
            "AND n.basis_version=a.assignment_version AND n.target_ref=a.room_id " +
            "WHERE a.reservation_status='confirmed' AND c.confirmed_assignment_version=a.assignment_version " +
            "AND q.status='approved' AND q.room_id=a.room_id AND q.check_in_date=a.check_in_date AND q.check_out_date=a.check_out_date " +
            "AND p.status='succeeded' AND p.result_json->>'$.roomId'=a.room_id " +
            "AND p.result_json->'$.assignmentVersion'=a.assignment_version " +
            "AND p.result_json->'$.reservationVersion'>p.basis_version AND p.result_json->'$.reservationVersion'<=a.reservation_version " +
            "AND (g.operation_key IS NULL OR g.change_id=c.change_id) " +
            "AND NOT EXISTS(SELECT 1 FROM operation r WHERE r.property_id=c.property_id AND r.reservation_id=c.reservation_id " +
            "AND r.change_id=c.change_id AND r.kind='access-revocation' AND r.basis_version<a.assignment_version " +
            "AND r.status NOT IN ('succeeded','cancelled')) "

    private fun review(rs: ResultSet) =
        GrantReview(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), true, rs.getLong(6))

    override fun find(changeId: String) =
        jdbc
            .query(
                scope + "AND c.stage IN ('awaiting-confirmations','preparing-access') AND c.change_id=?",
                { rs, _ ->
                    AccessPreparation(
                        review(rs),
                        rs.getDate(7).toLocalDate(),
                        rs.getDate(8).toLocalDate(),
                        rs.getString(9) == "preparing-access",
                        rs.getString(10),
                        rs.getString(11)?.toLongOrNull(),
                    )
                },
                changeId,
            ).singleOrNull()

    override fun prepared() =
        jdbc.query(
            scope + "AND c.stage IN ('preparing-access','dispatching-notice') AND g.status='succeeded' " +
                "AND g.result_json->>'$.grantId' IS NOT NULL AND (n.change_id IS NULL OR n.change_id=c.change_id) " +
                "ORDER BY c.created_at,c.change_id",
            { rs, _ ->
                PreparedAccess(
                    review(rs),
                    rs.getString(12),
                    rs.getString(9) == "dispatching-notice",
                    rs.getString(13),
                    rs.getString(14),
                    rs.getString(15)?.toLongOrNull(),
                    rs.getString(16),
                    rs.getString(17),
                )
            },
        )
}
