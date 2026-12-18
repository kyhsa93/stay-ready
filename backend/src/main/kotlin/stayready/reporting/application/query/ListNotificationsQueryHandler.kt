package stayready.reporting.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListNotificationsQueryHandler(
    private val notifications: NotificationReadPort,
    private val tx: Transactions,
) : QueryHandler<ListNotificationsQuery, ListNotificationsResult> {
    override fun execute(query: ListNotificationsQuery): ListNotificationsResult {
        query.scope.requireProperty(query.propertyId)
        return tx.snapshot { ListNotificationsResult(notifications.latest(query.propertyId)) }
    }
}
