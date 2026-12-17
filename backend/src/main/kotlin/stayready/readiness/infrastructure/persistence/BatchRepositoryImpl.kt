package stayready.readiness.infrastructure.persistence

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.domain.Batch
import stayready.readiness.domain.BatchRepository
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class BatchRepositoryImpl(
    private val jdbc: JdbcTemplate,
) : BatchRepository {
    override fun lockTimeZone(propertyId: String) =
        jdbc.queryForList("SELECT time_zone FROM property WHERE property_id=? FOR UPDATE", String::class.java, propertyId).singleOrNull()

    override fun findBatch(
        propertyId: String,
        checkId: String,
    ) = load(propertyId, checkId, "")

    override fun lockBatch(
        propertyId: String,
        checkId: String,
    ) = load(propertyId, checkId, " FOR UPDATE OF b FOR SHARE OF p")

    private fun load(
        propertyId: String,
        checkId: String,
        lock: String,
    ) = jdbc
        .query(
            "SELECT b.local_date,p.time_zone,b.status,b.updated_at FROM scheduled_property_check b JOIN property p USING(property_id) " +
                "WHERE b.property_id=? AND b.check_id=?" + lock,
            { rs, _ ->
                Batch
                    .restore(
                        propertyId,
                        checkId,
                        rs.getDate(1).toLocalDate(),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getTimestamp(4).toInstant(),
                    )
            },
            propertyId,
            checkId,
        ).singleOrNull()

    override fun saveBatch(batch: Batch) {
        with(batch) {
            if (pending) {
                jdbc.update(
                    "INSERT INTO scheduled_property_check(property_id,check_id,local_date,status,updated_at) VALUES(?,?,?,?,?)",
                    propertyId,
                    checkId,
                    date,
                    status,
                    Timestamp.from(updated),
                )
            } else {
                check(
                    jdbc.update(
                        "UPDATE scheduled_property_check SET status=?,updated_at=? WHERE property_id=? AND check_id=? AND status='pending'",
                        status,
                        Timestamp.from(updated),
                        propertyId,
                        checkId,
                    ) == 1,
                )
            }
        }
    }
}
