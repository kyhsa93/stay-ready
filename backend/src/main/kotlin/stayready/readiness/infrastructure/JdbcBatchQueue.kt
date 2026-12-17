package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.BatchQueue
import stayready.readiness.application.command.ExecuteBatchCommand

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcBatchQueue(
    private val jdbc: JdbcTemplate,
) : BatchQueue {
    override fun zones() =
        jdbc
            .query(
                "SELECT property_id,time_zone FROM property ORDER BY property_id",
                { rs, _ -> rs.getString(1) to rs.getString(2) },
            ).toMap()

    override fun pending() =
        jdbc.query(
            "SELECT property_id,check_id FROM scheduled_property_check WHERE status='pending' " +
                "ORDER BY updated_at,property_id,check_id LIMIT 100",
            { rs, _ -> ExecuteBatchCommand(rs.getString(1), rs.getString(2)) },
        )

    override fun checkStatus(id: String) =
        jdbc
            .queryForList("SELECT status FROM readiness_check WHERE check_id=?", String::class.java, id)
            .singleOrNull()
}
