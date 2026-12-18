package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.NotificationItem
import stayready.reporting.application.query.NotificationReadPort
import java.sql.ResultSet

internal const val NOTIFICATION_FIELDS =
    "e.event_id,e.producer,e.event_type,e.received_at," +
        "JSON_VALUE(e.envelope_json,'$.data.reservationId') AS rid,JSON_VALUE(e.envelope_json,'$.data.roomId') AS room," +
        "e.envelope_json->>'$.data.cleaned' AS cleaned,e.envelope_json->>'$.data.inspected' AS inspected," +
        "e.envelope_json->>'$.data.outOfService' AS broken,JSON_VALUE(e.envelope_json,'$.data.previousRoomId') AS previous_room"

internal fun ResultSet.notification() =
    NotificationItem(
        getString("event_id"),
        getString("producer"),
        getString("event_type"),
        getTimestamp("received_at").toInstant(),
        getString("rid"),
        getString("room"),
        getString("cleaned")?.toBooleanStrictOrNull(),
        getString("inspected")?.toBooleanStrictOrNull(),
        getString("broken")?.toBooleanStrictOrNull(),
        getString("previous_room"),
    )

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcNotificationListing(
    private val jdbc: JdbcTemplate,
) : NotificationReadPort {
    override fun latest(propertyId: String): List<NotificationItem> =
        jdbc.query(
            "SELECT $NOTIFICATION_FIELDS FROM event_inbox e " +
                "WHERE property_id=? AND producer IN ('pms','housekeeping','access','messaging') " +
                "ORDER BY received_at DESC,producer,event_id LIMIT 30",
            { row, _ -> row.notification() },
            propertyId,
        )
}
