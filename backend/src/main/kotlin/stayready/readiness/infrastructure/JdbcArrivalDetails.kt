package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.query.ArrivalReadPort
import stayready.readiness.application.query.StoredArrivalDetails
import stayready.readiness.application.query.StoredObservation
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcArrivalDetails(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
    private val clock: Clock,
) : ArrivalReadPort {
    override fun find(
        propertyId: String,
        reservationId: String,
    ): StoredArrivalDetails =
        tx.snapshot {
            val now = clock.instant()
            val zone =
                jdbc
                    .queryForList("SELECT time_zone FROM property WHERE property_id=?", String::class.java, propertyId)
                    .singleOrNull() ?: throw ApiFailure.missing()
            val day = BusinessDay.at(now, zone)
            val observations =
                jdbc
                    .query(
                        "SELECT condition_kind,status,reason_code,observed_at,last_confirmed_at," +
                            "JSON_TYPE(evidence_json->'$.assigneeId')='NULL' FROM condition_observation " +
                            "WHERE check_id=(SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? " +
                            "AND status='completed' ORDER BY generation DESC LIMIT 1)",
                        { rs, _ ->
                            rs.getString(1) to
                                StoredObservation(
                                    rs.getString(2),
                                    rs.getString(3),
                                    rs.getTimestamp(4).toInstant(),
                                    rs.getTimestamp(5)?.toInstant(),
                                    rs.getBoolean(6),
                                )
                        },
                        propertyId,
                        reservationId,
                    ).toMap()
            val change =
                jdbc
                    .query(
                        "SELECT change_id,blocked_reason FROM change_case WHERE property_id=? AND reservation_id=? " +
                            "AND stage NOT IN ('completed','cancelled') ORDER BY created_at DESC,change_id DESC LIMIT 1",
                        { rs, _ -> rs.getString(1) to rs.getString(2) },
                        propertyId,
                        reservationId,
                    ).singleOrNull()
            jdbc
                .query(
                    "SELECT room_id,check_in_at,reservation_version,last_checked_at,readiness FROM arrival " +
                        "WHERE property_id=? AND reservation_id=? AND check_in_date=? AND reservation_status='confirmed' AND readiness<>'excluded'",
                    { rs, _ ->
                        val room = rs.getString(1)
                        val checkIn = rs.getTimestamp(2).toInstant()
                        StoredArrivalDetails(
                            reservationId,
                            room,
                            checkIn,
                            rs.getString(5),
                            rs.getLong(3),
                            rs.getTimestamp(4)?.toInstant(),
                            observations,
                            change?.first,
                            change?.second,
                            now,
                        )
                    },
                    propertyId,
                    reservationId,
                    day.date,
                ).singleOrNull() ?: throw ApiFailure.missing()
        }
}
