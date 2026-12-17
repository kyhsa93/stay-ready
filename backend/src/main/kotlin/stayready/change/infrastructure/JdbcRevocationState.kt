package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.RevocationState
import stayready.change.domain.GrantReview

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcRevocationState(
    private val jdbc: JdbcTemplate,
) : RevocationState {
    override fun confirmedAssignments(
        after: String?,
        changeId: String?,
    ) = jdbc.query(
        "SELECT a.property_id,a.reservation_id,c.change_id,a.room_id,a.assignment_version,a.check_generation FROM change_case c " +
            "JOIN arrival a USING(property_id,reservation_id) JOIN room_proposal p USING(change_id) " +
            "WHERE c.stage IN ('awaiting-confirmations','preparing-access') " +
            "AND c.confirmed_assignment_version=a.assignment_version " +
            "AND p.room_id=a.room_id AND p.status='approved' AND a.reservation_status='confirmed' AND (? IS NULL OR c.change_id > ?) " +
            "AND (? IS NULL OR c.change_id = ?) ORDER BY c.change_id LIMIT 16",
        {
            rs,
            _,
            ->
            GrantReview(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), true, rs.getLong(6))
        },
        after,
        after,
        changeId,
        changeId,
    )

    override fun existing(review: GrantReview) =
        jdbc
            .query(
                "SELECT basis_version,target_ref FROM operation WHERE property_id=? AND reservation_id=? AND kind='access-revocation' " +
                    "AND (status IN ('succeeded','permanent-failure') OR " +
                    "COALESCE(JSON_TYPE(JSON_EXTRACT(request_json,'$._checkGeneration')),'NULL')<>'INTEGER' OR " +
                    "CAST(JSON_UNQUOTE(JSON_EXTRACT(request_json,'$._checkGeneration')) AS SIGNED)>=?)",
                { rs, _ -> rs.getLong(1) to rs.getString(2) },
                review.property,
                review.reservation,
                review.generation,
            ).toSet()
}
