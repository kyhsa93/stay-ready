package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.command.CancelledOperationLock

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCancelledOperations(
    private val jdbc: JdbcTemplate,
) : CancelledOperationLock {
    override fun changeId(
        key: String,
        property: String,
        reservation: String,
    ) = jdbc
        .queryForList(
            "SELECT change_id FROM operation WHERE operation_key=? AND property_id=? AND reservation_id=? FOR UPDATE",
            String::class.java,
            key,
            property,
            reservation,
        ).single()
}
