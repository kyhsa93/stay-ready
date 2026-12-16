package stayready.dispatch.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.bus.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListChangeOperationsQueryHandler(
    private val port: ChangeOperationReadPort,
) : QueryHandler<ListChangeOperationsQuery, List<ChangeOperation>> {
    override fun execute(query: ListChangeOperationsQuery): List<ChangeOperation> {
        query.scope.requireProperty(query.propertyId)
        return port.find(query.propertyId, query.reservationId, query.changeId)
    }
}
