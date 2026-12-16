package stayready.readiness.infrastructure.persistence

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.domain.BatchArrival
import stayready.readiness.domain.BatchArrivalRepository
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class BatchArrivalRepositoryImpl(
    private val jdbc: JdbcTemplate,
) : BatchArrivalRepository {
    override fun saveBatchArrival(arrival: BatchArrival) {
        with(arrival) {
            jdbc.update(
                "INSERT INTO arrival(property_id,reservation_id,reservation_version,required_room_grade,check_in_at,check_in_date," +
                    "check_out_date,reservation_status,readiness,priority) VALUES (?,?,?,?,?,?,?,?,?,?) " +
                    "ON DUPLICATE KEY UPDATE reservation_id=reservation_id",
                propertyId,
                reservationId,
                version,
                grade,
                Timestamp.from(checkInAt),
                checkInDate,
                checkOutDate,
                status,
                readiness,
                priority,
            )
        }
    }
}
