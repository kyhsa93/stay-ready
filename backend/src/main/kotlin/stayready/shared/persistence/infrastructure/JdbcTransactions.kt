package stayready.shared.persistence.infrastructure

import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import stayready.shared.transaction.application.Transactions

internal class JdbcTransactions(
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
}
