package stayready.dispatch.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.dispatch.application.query.ChangeOperation
import stayready.dispatch.application.query.ChangeOperationReadPort

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcChangeOperations(
    private val jdbc: JdbcTemplate,
) : ChangeOperationReadPort {
    override fun find(
        propertyId: String,
        reservationId: String,
        changeId: String,
    ) = jdbc.query(
        "SELECT kind,status,updated_at FROM operation WHERE property_id=? AND reservation_id=? AND change_id=? " +
            "ORDER BY created_at,operation_key",
        { row, _ -> ChangeOperation(row.getString(1), row.getString(2), row.getTimestamp(3).toInstant()) },
        propertyId,
        reservationId,
        changeId,
    )
}
