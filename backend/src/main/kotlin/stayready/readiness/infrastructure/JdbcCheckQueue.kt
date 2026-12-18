package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.CheckQueue
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.CheckWork
import java.sql.Timestamp
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCheckQueue(
    private val jdbc: JdbcTemplate,
    private val clock: Clock = Clock.systemUTC(),
) : CheckQueue {
    override fun lockPropertyZone(property: String): ZoneId =
        ZoneId.of(jdbc.queryForObject("SELECT time_zone FROM property WHERE property_id=? FOR SHARE", String::class.java, property))

    private val candidates = ArrayDeque<String>()
    private var after: Pair<LocalDateTime, String>? = null

    private var through: Pair<LocalDateTime, String>? = null

    @Synchronized
    override fun pending(): String? {
        if (candidates.isNotEmpty()) return candidates.removeFirst()
        val cursor = after
        val end = through
        val boundary =
            if (cursor == null || end == null) {
                ""
            } else {
                "AND (requested_at > ? OR (requested_at = ? AND check_id > ?)) " +
                    "AND (requested_at < ? OR (requested_at = ? AND check_id <= ?)) "
            }
        val args: Array<Any> =
            if (cursor == null || end == null) {
                emptyArray()
            } else {
                arrayOf(cursor.first, cursor.first, cursor.second, end.first, end.first, end.second)
            }
        val cutoff = Timestamp.from(clock.instant().minusSeconds(60))
        val select =
            "SELECT requested_at,check_id FROM readiness_check WHERE status='pending' " +
                "AND (trigger_kind <> 'scheduled' OR requested_at <= ?) "
        val mapper = RowMapper { rs, _ -> rs.getObject(1, LocalDateTime::class.java) to rs.getString(2) }
        val page = jdbc.query(select + boundary + "ORDER BY requested_at,check_id LIMIT 100", mapper, cutoff, *args)
        val limit =
            if (page.size < 100) {
                null
            } else {
                end ?: jdbc.query(select + "ORDER BY requested_at DESC,check_id DESC LIMIT 1", mapper, cutoff).firstOrNull()
            }
        through = limit?.takeUnless { it == page.last() }
        after = through?.let { page.last() }
        page.forEach { candidates.addLast(it.second) }
        return candidates.removeFirstOrNull()
    }

    override fun load(id: String) =
        jdbc
            .query(
                "SELECT c.*,a.reservation_version,a.check_generation,a.check_in_at,a.reservation_status,p.time_zone, " +
                    "COALESCE(c.notice_id,(SELECT x.notice_id FROM change_case x WHERE x.property_id=c.property_id " +
                    "AND x.reservation_id=c.reservation_id AND x.confirmed_assignment_version=c.assignment_version " +
                    "AND x.notice_id IS NOT NULL AND x.stage IN ('rechecking','blocked') " +
                    "AND NOT (x.blocked_reason <=> 'assignment-superseded') ORDER BY x.created_at DESC,x.change_id DESC LIMIT 1)) " +
                    "AS expected_notice " +
                    "FROM readiness_check c JOIN arrival a USING(property_id,reservation_id) JOIN property p USING(property_id) " +
                    "WHERE c.check_id=? AND c.status='pending'",
                { rs, _ ->
                    val ticket =
                        CheckTicket(
                            id,
                            rs.getString("property_id"),
                            rs.getString("reservation_id"),
                            rs.getLong("generation"),
                            rs.getLong("reservation_version"),
                            rs.getObject("assignment_version") as Long?,
                        )
                    CheckWork(
                        ticket,
                        rs.getString("trigger_kind"),
                        rs.getString("expected_notice"),
                        ZoneId.of(rs.getString("time_zone")),
                        rs.getTimestamp("check_in_at").toInstant(),
                        ticket.generation == rs.getLong("check_generation") && rs.getString("reservation_status") != "cancelled",
                    )
                },
                id,
            ).singleOrNull()

    override fun lastConfirmed(ticket: CheckTicket) =
        jdbc
            .query(
                "SELECT condition_kind,MAX(last_confirmed_at) FROM condition_observation JOIN readiness_check USING(check_id) " +
                    "WHERE property_id=? AND reservation_id=? AND readiness_check.status='completed' " +
                    "AND last_confirmed_at IS NOT NULL GROUP BY condition_kind",
                { rs, _ -> rs.getString(1) to rs.getTimestamp(2).toInstant() },
                ticket.property,
                ticket.reservation,
            ).toMap()

    override fun blockedReason(ticket: CheckTicket) =
        jdbc
            .queryForList(
                "SELECT blocked_reason FROM change_case WHERE property_id=? AND reservation_id=? " +
                    "AND stage NOT IN ('completed','cancelled') " +
                    "ORDER BY created_at DESC,change_id DESC LIMIT 1",
                String::class.java,
                ticket.property,
                ticket.reservation,
            ).singleOrNull()
}
