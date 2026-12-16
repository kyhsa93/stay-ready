package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.query.BatchReadPort
import stayready.readiness.application.query.GetBatchResult

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcBatchDetails(
    private val jdbc: JdbcTemplate,
) : BatchReadPort {
    override fun find(
        propertyId: String,
        checkId: String,
    ): GetBatchResult? =
        jdbc
            .query(
                "SELECT check_id,status,updated_at FROM scheduled_property_check WHERE property_id=? AND check_id=?",
                { rs, _ -> GetBatchResult(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()) },
                propertyId,
                checkId,
            ).singleOrNull()
}
