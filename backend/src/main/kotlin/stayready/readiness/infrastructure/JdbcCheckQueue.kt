package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.CheckQueue
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.CheckWork
import stayready.readiness.application.event.CheckCompletedEvent
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCheckQueue(
    private val jdbc: JdbcTemplate,
    private val mapper: JsonMapper,
) : CheckQueue {
    override fun lockPropertyZone(property: String): ZoneId =
        ZoneId.of(jdbc.queryForObject("SELECT time_zone FROM property WHERE property_id=? FOR SHARE", String::class.java, property))

    override fun pending() =
        jdbc
            .queryForList(
                "SELECT check_id FROM readiness_check WHERE status='pending' AND trigger_kind <> 'scheduled' " +
                    "ORDER BY requested_at,check_id",
                String::class.java,
            ).requireNoNulls()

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

    override fun save(check: CheckCompletedEvent) {
        val ticket = check.work.ticket
        check.work.noticeId?.let {
            jdbc.update("UPDATE readiness_check SET notice_id=? WHERE check_id=? AND notice_id IS NULL", it, ticket.id)
        }
        val facts = check.evidence
        val booking = facts.reservation?.value
        val reservation = check.assessment.conditions.getValue("reservation")
        if (booking != null && reservation.status != "unknown" && reservation.reasonCode != "invalid-period") {
            val day = booking.checkInAt.atZone(check.work.zone).toLocalDate()
            jdbc.update(
                "UPDATE arrival SET reservation_version=?,assignment_version=?,room_id=?,required_room_grade=?,check_in_at=?," +
                    "check_in_date=?,check_out_date=?,reservation_status=? WHERE property_id=? AND reservation_id=?",
                booking.reservationVersion,
                booking.assignmentVersion,
                booking.assignments.firstOrNull()?.roomId,
                booking.requiredRoomGrade,
                Timestamp.from(booking.checkInAt),
                day,
                booking.checkOutDate,
                booking.status,
                ticket.property,
                ticket.reservation,
            )
        }
        for ((kind, condition) in check.assessment.conditions) {
            val source =
                when (kind) {
                    "reservation", "assignment" -> facts.reservation
                    "housekeeping" -> facts.housekeeping
                    "access" -> facts.grants
                    "notice" -> facts.notices
                    else -> error(kind)
                }
            val sourceId = if (kind == "housekeeping") booking?.assignments?.firstOrNull()?.roomId else ticket.reservation
            val observedAt =
                if (condition.status == "unknown") {
                    source?.observedAt ?: check.at
                } else {
                    requireNotNull(
                        condition.lastConfirmedAt,
                    )
                }
            jdbc.update(
                "INSERT INTO condition_observation(check_id,condition_kind,status,reason_code,source_id,source_version," +
                    "observed_at,last_confirmed_at,evidence_json) VALUES (?,?,?,?,?,?,?,?,?)",
                ticket.id,
                kind,
                condition.status,
                condition.reasonCode,
                sourceId,
                source?.sourceVersion,
                Timestamp.from(observedAt),
                condition.lastConfirmedAt?.let(Timestamp::from),
                source?.value?.let(mapper::writeValueAsString),
            )
        }
    }
}
