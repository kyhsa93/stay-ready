package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcReservationHistory(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
) : ReservationHistory {
    override fun record(entry: HistoryEntry): Boolean =
        with(entry) {
            checkNotNull(
                tx.withArrivalLock(propertyId, reservationId) {
                    val at = Timestamp.from(occurredAt)
                    if (duplicate(at)) return@withArrivalLock false
                    append(at)
                    true
                },
            )
        }

    override fun recordAcceptedCheck(entry: HistoryEntry) {
        entry.append(Timestamp.from(entry.occurredAt))
    }

    private fun HistoryEntry.append(at: Timestamp) {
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

    private fun HistoryEntry.duplicate(at: Timestamp): Boolean =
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
