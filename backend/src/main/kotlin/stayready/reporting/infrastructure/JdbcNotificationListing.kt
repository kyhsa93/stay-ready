package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.NotificationItem
import stayready.reporting.application.query.NotificationReadPort

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcNotificationListing(
    private val jdbc: JdbcTemplate,
) : NotificationReadPort {
    override fun latest(propertyId: String): List<NotificationItem> =
        jdbc.query(
            "SELECT event_id,producer,event_type,received_at," +
                "JSON_VALUE(envelope_json,'$.data.reservationId'),JSON_VALUE(envelope_json,'$.data.roomId')," +
                "envelope_json->>'$.data.cleaned',envelope_json->>'$.data.inspected',envelope_json->>'$.data.outOfService' " +
                "FROM event_inbox WHERE property_id=? AND producer IN ('pms','housekeeping','access','messaging') " +
                "ORDER BY received_at DESC,producer,event_id LIMIT 30",
            { row, _ ->
                NotificationItem(
                    row.getString(1),
                    row.getString(2),
                    row.getString(3),
                    row.getTimestamp(4).toInstant(),
                    row.getString(5),
                    row.getString(6),
                    row.getString(7)?.toBooleanStrictOrNull(),
                    row.getString(8)?.toBooleanStrictOrNull(),
                    row.getString(9)?.toBooleanStrictOrNull(),
                )
            },
            propertyId,
        )
}
