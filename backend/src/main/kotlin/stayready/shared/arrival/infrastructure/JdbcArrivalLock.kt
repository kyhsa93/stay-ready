package stayready.shared.arrival.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.transaction.application.Transactions
import java.util.Optional

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
internal class JdbcArrivalLock(
    private val jdbc: JdbcTemplate,
    private val transactions: Transactions,
) : ArrivalLock {
    override fun <T : Any> withArrivalLock(
        propertyId: String,
        reservationId: String,
        block: () -> T,
    ): T? {
        require(propertyId.isNotBlank() && reservationId.isNotBlank())
        return transactions
            .write {
                val rows =
                    jdbc.queryForList(
                        "SELECT 1 FROM arrival WHERE property_id = ? AND reservation_id = ? FOR UPDATE",
                        Int::class.java,
                        propertyId,
                        reservationId,
                    )
                if (rows.isEmpty()) Optional.empty<T>() else Optional.of(block())
            }.orElse(null)
    }
}
