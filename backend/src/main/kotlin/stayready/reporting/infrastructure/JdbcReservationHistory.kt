package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow
import stayready.shared.arrival.application.ArrivalLock
import java.sql.Timestamp
import java.time.Instant
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcReservationHistory(
    private val jdbc: JdbcTemplate,
    private val arrivalLock: ArrivalLock,
) : HistoryProjection {
    override fun linkRoom(
        property: String,
        eventId: String,
        at: Instant,
    ) {
        val zone = jdbc.queryForObject("SELECT time_zone FROM property WHERE property_id=?", String::class.java, property)
        val day = at.atZone(ZoneId.of(zone)).toLocalDate()
        val matches =
            jdbc.queryForList(
                "SELECT a.reservation_id FROM arrival a JOIN event_inbox e ON e.property_id=a.property_id " +
                    "AND JSON_VALUE(e.envelope_json,'$.data.roomId')=a.room_id " +
                    "WHERE e.producer='housekeeping' AND e.event_id=? AND a.property_id=? " +
                    "AND a.check_in_date=? AND a.reservation_status='confirmed' LIMIT 2",
                String::class.java,
                eventId,
                property,
                day,
            )
        val reservation = matches.singleOrNull() ?: return
        HistoryRow(property, reservation, at, "room-event-link", "received", eventId).append(Timestamp.from(at))
    }

    override fun appendCheck(
        entry: HistoryRow,
        skipUnchanged: Boolean,
    ) {
        if (skipUnchanged && entry.sameAsLastCheck()) return
        entry.append(Timestamp.from(entry.occurredAt))
    }

    private fun HistoryRow.sameAsLastCheck(): Boolean =
        jdbc
            .query(
                "SELECT result,reason FROM reservation_history WHERE property_id=? AND reservation_id=? " +
                    "AND kind='recheck' ORDER BY occurred_at DESC,history_id DESC LIMIT 1 FOR UPDATE",
                { row, _ -> row.getString("result") == result && row.getString("reason") == reason },
                propertyId,
                reservationId,
            ).singleOrNull() == true

    override fun record(entry: HistoryRow): Boolean =
        with(entry) {
            checkNotNull(
                arrivalLock.withArrivalLock(propertyId, reservationId) {
                    val at = Timestamp.from(occurredAt)
                    if (duplicate(at)) return@withArrivalLock false
                    append(at)
                    true
                },
            )
        }

    private fun HistoryRow.append(at: Timestamp) {
        jdbc.update(
            "INSERT INTO reservation_history(property_id,reservation_id,change_id,operation_key," +
                "occurred_at,kind,result,reason) " +
                "VALUES (?,?,?,?,?,?,?,?)",
            propertyId,
            reservationId,
            changeId,
            operationKey,
            at,
            kind,
            result,
            reason,
        )
    }

    private fun HistoryRow.duplicate(at: Timestamp): Boolean =
        if (operationKey == null) {
            jdbc
                .queryForList(
                    "SELECT 1 FROM reservation_history WHERE property_id=? AND reservation_id=? " +
                        "AND operation_key IS NULL " +
                        "AND change_id <=> ? AND kind=? AND result=? AND reason <=> ? AND occurred_at=? LIMIT 1 FOR UPDATE",
                    Int::class.java,
                    propertyId,
                    reservationId,
                    changeId,
                    kind,
                    result,
                    reason,
                    at,
                ).isNotEmpty()
        } else {
            jdbc
                .queryForList(
                    "SELECT result=? AND reason <=> ? FROM reservation_history WHERE property_id=? " +
                        "AND reservation_id=? " +
                        "AND change_id <=> ? AND operation_key=? AND kind=? ORDER BY history_id DESC LIMIT 1 FOR UPDATE",
                    Boolean::class.java,
                    result,
                    reason,
                    propertyId,
                    reservationId,
                    changeId,
                    operationKey,
                    kind,
                ).singleOrNull() == true
        }
}
