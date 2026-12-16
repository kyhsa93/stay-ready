package stayready.dispatch.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListChangeOperationsQueryHandler(
    private val port: ChangeOperationReadPort,
) {
    fun execute(query: ListChangeOperationsQuery): List<ChangeOperation> {
        query.scope.requireProperty(query.propertyId)
        return port.find(query.propertyId, query.reservationId, query.changeId)
    }
}
