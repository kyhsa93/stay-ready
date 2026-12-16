package stayready.platform.infrastructure

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import stayready.platform.application.Transactions
import stayready.platform.domain.ReservationRef

internal class JdbcTransactions(
    private val jdbc: JdbcTemplate,
    manager: PlatformTransactionManager,
) : Transactions {
    private val writes = TransactionTemplate(manager)
    private val reads =
        TransactionTemplate(manager).apply {
            isReadOnly = true
            isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
        }

    override fun <T : Any> write(block: () -> T): T = checkNotNull(writes.execute { block() })

    override fun <T : Any> snapshot(block: () -> T): T = checkNotNull(reads.execute { block() })

    override fun <T : Any> withArrivalLock(
        propertyId: String,
        reservationId: String,
        block: () -> T,
    ): T? {
        val ref = ReservationRef(propertyId, reservationId)
        return writes.execute {
            val rows =
                jdbc.queryForList(
                    "SELECT 1 FROM arrival WHERE property_id = ? AND reservation_id = ? FOR UPDATE",
                    Int::class.java,
                    ref.propertyId,
                    ref.reservationId,
                )
            if (rows.isEmpty()) null else block()
        }
    }
}
