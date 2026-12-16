package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.readiness.application.command.CancellationStore
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCancellationStore(
    private val jdbc: JdbcTemplate,
) : CancellationStore {
    override fun exclude(event: ReservationCancelledEvent): Boolean =
        jdbc.update(
            "UPDATE arrival SET reservation_status='cancelled',readiness='excluded',priority='normal',reservation_version=?," +
                "row_version=row_version+1 WHERE property_id=? AND reservation_id=? AND reservation_version<=? AND reservation_status='confirmed'",
            event.reservationVersion,
            event.propertyId,
            event.reservationId,
            event.reservationVersion,
        ) == 1

    override fun closeProblems(event: ReservationCancelledEvent) {
        jdbc.update(
            "UPDATE readiness_problem SET closed_at=? WHERE property_id=? AND reservation_id=? AND closed_at IS NULL",
            Timestamp.from(event.occurredAt),
            event.propertyId,
            event.reservationId,
        )
    }
}
