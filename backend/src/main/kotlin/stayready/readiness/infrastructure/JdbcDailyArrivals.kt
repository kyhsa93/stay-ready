package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import stayready.readiness.application.query.ArrivalPosition
import stayready.readiness.application.query.DailyArrivalReadPort
import stayready.readiness.application.query.StoredDailyArrival
import stayready.readiness.application.query.StoredObservation
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcDailyArrivals(
    private val jdbc: JdbcTemplate,
) : DailyArrivalReadPort {
    override fun timeZone(propertyId: String) =
        jdbc.queryForList("SELECT time_zone FROM property WHERE property_id=?", String::class.java, propertyId).singleOrNull()

    private class Arrival(
        val readiness: String,
        val priority: String,
        val roomId: String?,
        val checkIn: Instant,
        val checked: Boolean,
        val blockedReason: String?,
    ) {
        val observations = mutableMapOf<String, StoredObservation>()
    }

    private val eligible = "property_id=? AND check_in_date=? AND reservation_status='confirmed' AND readiness<>'excluded' "

    override fun position(
        propertyId: String,
        date: LocalDate,
        id: String,
    ) = jdbc
        .query(
            "SELECT check_in_at,reservation_id FROM arrival WHERE ${eligible}AND reservation_id=?",
            { rs, _ -> ArrivalPosition(rs.getTimestamp(1).toInstant(), rs.getString(2)) },
            propertyId,
            date,
            id,
        ).singleOrNull()

    override fun scan(
        propertyId: String,
        date: LocalDate,
        after: ArrivalPosition?,
        chunkSize: Int,
    ) = sequence {
        require(chunkSize > 0)
        var boundary = after
        while (true) {
            val page = readPage(propertyId, date, boundary, chunkSize)
            yieldAll(page)
            if (page.size < chunkSize) break
            boundary = page.last().let { ArrivalPosition(it.checkIn, it.id) }
        }
    }

    private fun readPage(
        propertyId: String,
        date: LocalDate,
        after: ArrivalPosition?,
        chunkSize: Int,
    ): List<StoredDailyArrival> {
        val args = mutableListOf<Any>(propertyId, date)
        val boundary =
            if (after == null) {
                ""
            } else {
                val time = Timestamp.from(after.checkIn)
                args.addAll(listOf(time, time, after.id))
                "AND (check_in_at>? OR (check_in_at=? AND reservation_id>?)) "
            }
        args.add(chunkSize)
        val rows = mutableMapOf<String, Arrival>()
        jdbc.query(
            "SELECT a.reservation_id,a.readiness,a.priority,a.room_id,a.check_in_at,a.last_checked_at,c.check_id," +
                "o.condition_kind,o.status,o.reason_code,o.observed_at,o.last_confirmed_at," +
                "JSON_TYPE(o.evidence_json->'$.assigneeId')='NULL' AS missing_assignee," +
                "(SELECT x.blocked_reason FROM change_case x WHERE x.property_id=a.property_id AND x.reservation_id=a.reservation_id " +
                "AND x.stage NOT IN ('completed','cancelled') ORDER BY x.created_at DESC,x.change_id DESC LIMIT 1) AS blocked_reason " +
                "FROM (SELECT property_id,reservation_id,readiness,priority,room_id,check_in_at,last_checked_at " +
                "FROM arrival WHERE $eligible${boundary}ORDER BY check_in_at,reservation_id LIMIT ?) a " +
                "LEFT JOIN readiness_check c ON c.check_id=(SELECT r.check_id FROM readiness_check r " +
                "WHERE r.property_id=a.property_id AND r.reservation_id=a.reservation_id AND r.status='completed' " +
                "ORDER BY r.generation DESC LIMIT 1) LEFT JOIN condition_observation o ON o.check_id=c.check_id " +
                "ORDER BY a.check_in_at,a.reservation_id",
            RowCallbackHandler { rs ->
                val row =
                    rows.getOrPut(rs.getString("reservation_id")) {
                        Arrival(
                            rs.getString("readiness"),
                            rs.getString("priority"),
                            rs.getString("room_id"),
                            rs.getTimestamp("check_in_at").toInstant(),
                            rs.getString("check_id") != null || rs.getTimestamp("last_checked_at") != null,
                            rs.getString("blocked_reason"),
                        )
                    }
                val kind = rs.getString("condition_kind") ?: return@RowCallbackHandler
                row.observations[kind] =
                    StoredObservation(
                        rs.getString("status"),
                        rs.getString("reason_code"),
                        rs.getTimestamp("observed_at").toInstant(),
                        rs.getTimestamp("last_confirmed_at")?.toInstant(),
                        rs.getBoolean("missing_assignee"),
                    )
            },
            *args.toTypedArray(),
        )
        return rows.map { (id, row) ->
            StoredDailyArrival(id, row.checkIn, row.roomId, row.readiness, row.priority, row.checked, row.blockedReason, row.observations)
        }
    }
}
