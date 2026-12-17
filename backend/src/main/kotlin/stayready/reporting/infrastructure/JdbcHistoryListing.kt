package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.HistoryItem
import stayready.reporting.application.query.HistoryReadPort
import stayready.reporting.application.query.HistoryRecord
import stayready.shared.security.application.ApiFailure
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcHistoryListing(
    private val jdbc: JdbcTemplate,
) : HistoryReadPort {
    override fun exists(
        propertyId: String,
        reservationId: String,
    ) = jdbc
        .queryForList(
            "SELECT 1 FROM arrival WHERE property_id=? AND reservation_id=?",
            Int::class.java,
            propertyId,
            reservationId,
        ).isNotEmpty()

    override fun page(
        propertyId: String,
        reservationId: String,
        after: Long?,
        size: Int,
    ): List<HistoryRecord> {
        val parameters = mutableListOf<Any>(propertyId, reservationId)
        val boundary =
            if (after == null) {
                ""
            } else {
                val at =
                    jdbc
                        .queryForList(
                            "SELECT occurred_at FROM reservation_history WHERE property_id=? AND reservation_id=? AND history_id=?",
                            Timestamp::class.java,
                            propertyId,
                            reservationId,
                            after,
                        ).singleOrNull() ?: throw ApiFailure(400, "invalid-parameter", "이력 커서를 확인하세요.")
                parameters.add(at)
                parameters.add(after)
                "AND (occurred_at,history_id) < (?,?) "
            }
        parameters.add(size)
        return jdbc.query(
            "SELECT history_id,occurred_at,kind,result,reason,operation_key,change_id FROM reservation_history " +
                "WHERE property_id=? AND reservation_id=? " + boundary + "ORDER BY occurred_at DESC,history_id DESC LIMIT ?",
            { rs, _ ->
                HistoryRecord(
                    rs.getLong("history_id"),
                    HistoryItem(
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("kind"),
                        rs.getString("result"),
                        rs.getString("reason"),
                        rs.getString("operation_key"),
                        rs.getString("change_id"),
                    ),
                )
            },
            *parameters.toTypedArray(),
        )
    }
}
