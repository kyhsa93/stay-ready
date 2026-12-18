package stayready.shared.persistence.infrastructure

import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import stayready.shared.transaction.application.Transactions
import java.sql.SQLException

internal class JdbcTransactions(
    manager: PlatformTransactionManager,
) : Transactions {
    private val writes = TransactionTemplate(manager)
    private val reads =
        TransactionTemplate(manager).apply {
            isReadOnly = true
            isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
        }

    override fun rolledBackByDeadlock(error: RuntimeException): Boolean =
        !TransactionSynchronizationManager.isActualTransactionActive() &&
            generateSequence<Throwable>(error) { it.cause }.any { it is SQLException && it.errorCode == 1213 && it.sqlState == "40001" }

    override fun <T : Any> write(block: () -> T): T = checkNotNull(writes.execute { block() })

    override fun <T : Any> snapshot(block: () -> T): T = checkNotNull(reads.execute { block() })
}
