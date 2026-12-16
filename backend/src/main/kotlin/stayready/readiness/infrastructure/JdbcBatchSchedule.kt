package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.BatchSchedule
import stayready.readiness.application.command.ScheduleBatchCommand
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcBatchSchedule(
    private val jdbc: JdbcTemplate,
) : BatchSchedule {
    override fun lockTimeZone(propertyId: String): String? =
        jdbc.queryForList("SELECT time_zone FROM property WHERE property_id=? FOR UPDATE", String::class.java, propertyId).singleOrNull()

    override fun scheduledDate(
        propertyId: String,
        checkId: String,
    ): LocalDate? =
        jdbc
            .query(
                "SELECT local_date FROM scheduled_property_check WHERE property_id=? AND check_id=? FOR UPDATE",
                { rs, _ -> rs.getDate(1).toLocalDate() },
                propertyId,
                checkId,
            ).singleOrNull()

    override fun insert(
        command: ScheduleBatchCommand,
        at: Instant,
    ) {
        jdbc.update(
            "INSERT INTO scheduled_property_check(property_id,check_id,local_date,status,updated_at) VALUES(?,?,?,'pending',?)",
            command.propertyId,
            command.checkId,
            command.localDate,
            Timestamp.from(at),
        )
    }
}
