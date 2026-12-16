package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import stayready.readiness.application.query.DailyArrivalReadPort
import stayready.readiness.application.query.DailyArrivalStatus
import stayready.readiness.domain.CurrentAssessment
import stayready.readiness.domain.StoredObservation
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

        fun status(
            id: String,
            now: Instant,
        ): DailyArrivalStatus {
            if (!checked) return DailyArrivalStatus(id, checkIn, roomId, readiness, priority, emptyList())
            val assessment = CurrentAssessment.from(observations, readiness == "ready", roomId != null, checkIn, now, blockedReason)
            return DailyArrivalStatus(id, checkIn, roomId, assessment.readiness, assessment.priority, assessment.reasonCodes)
        }
    }

    override fun statuses(
        propertyId: String,
        date: LocalDate,
        asOf: Instant,
    ): List<DailyArrivalStatus> {
        val rows = mutableMapOf<String, Arrival>()
        jdbc.query(
            "SELECT a.reservation_id,a.readiness,a.priority,a.room_id,a.check_in_at,a.last_checked_at,c.check_id," +
                "o.condition_kind,o.status,o.reason_code,o.observed_at,o.last_confirmed_at," +
                "JSON_TYPE(o.evidence_json->'$.assigneeId')='NULL' AS missing_assignee," +
                "(SELECT x.blocked_reason FROM change_case x WHERE x.property_id=a.property_id AND x.reservation_id=a.reservation_id " +
                "AND x.stage NOT IN ('completed','cancelled') ORDER BY x.created_at DESC,x.change_id DESC LIMIT 1) AS blocked_reason " +
                "FROM arrival a LEFT JOIN readiness_check c ON c.check_id=(SELECT r.check_id FROM readiness_check r " +
                "WHERE r.property_id=a.property_id AND r.reservation_id=a.reservation_id AND r.status='completed' " +
                "ORDER BY r.generation DESC LIMIT 1) LEFT JOIN condition_observation o ON o.check_id=c.check_id " +
                "WHERE a.property_id=? AND a.check_in_date=? AND a.reservation_status='confirmed' AND a.readiness<>'excluded' " +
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
            propertyId,
            date,
        )
        return rows.map { (id, row) -> row.status(id, asOf) }
    }
}
