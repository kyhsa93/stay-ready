package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.adapter.Arrival
import stayready.readiness.application.command.BatchQueue
import stayready.readiness.application.command.ExecuteBatchCommand
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcBatchQueue(
    private val jdbc: JdbcTemplate,
) : BatchQueue {
    override fun zones() =
        jdbc
            .query(
                "SELECT property_id,time_zone FROM property ORDER BY property_id",
                { rs, _ -> rs.getString(1) to rs.getString(2) },
            ).toMap()

    override fun pending() =
        jdbc.query(
            "SELECT property_id,check_id FROM scheduled_property_check WHERE status='pending' ORDER BY updated_at,property_id,check_id",
            { rs, _ -> ExecuteBatchCommand(rs.getString(1), rs.getString(2)) },
        )

    override fun target(command: ExecuteBatchCommand) =
        jdbc
            .query(
                "SELECT b.local_date,p.time_zone FROM scheduled_property_check b JOIN property p ON p.property_id=b.property_id " +
                    "WHERE b.property_id=? AND b.check_id=? AND b.status='pending'",
                { rs, _ -> rs.getDate(1).toLocalDate() to rs.getString(2) },
                command.propertyId,
                command.checkId,
            ).singleOrNull()

    override fun ensureArrival(
        property: String,
        date: LocalDate,
        arrival: Arrival,
    ) {
        jdbc.update(
            "INSERT INTO arrival(property_id,reservation_id,reservation_version,required_room_grade,check_in_at,check_in_date," +
                "check_out_date,reservation_status,readiness,priority) VALUES (?,?,?,?,?,?,?,'confirmed','not-ready','normal') " +
                "ON DUPLICATE KEY UPDATE reservation_id=reservation_id",
            property,
            arrival.id,
            arrival.reservationVersion,
            arrival.requiredRoomGrade,
            Timestamp.from(arrival.checkInAt),
            date,
            arrival.checkOutDate,
        )
    }

    override fun checkStatus(id: String) =
        jdbc
            .queryForList("SELECT status FROM readiness_check WHERE check_id=?", String::class.java, id)
            .singleOrNull()

    override fun finish(
        command: ExecuteBatchCommand,
        success: Boolean,
        at: Instant,
    ) {
        jdbc.update(
            "UPDATE scheduled_property_check SET status=?,updated_at=? WHERE property_id=? AND check_id=? AND status='pending'",
            if (success) "succeeded" else "failed",
            Timestamp.from(at),
            command.propertyId,
            command.checkId,
        )
    }
}
