package stayready.change.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.query.ListChangeOperationsQuery
import stayready.platform.application.ApiFailure
import stayready.platform.application.Transactions
import stayready.platform.application.bus.QueryBus
import stayready.platform.application.bus.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetRoomChangeQueryHandler(
    private val port: RoomChangeReadPort,
    private val queryBus: QueryBus,
    private val tx: Transactions,
) : QueryHandler<GetRoomChangeQuery, GetRoomChangeResult> {
    override fun execute(query: GetRoomChangeQuery): GetRoomChangeResult {
        query.scope.requireProperty(query.propertyId)
        return tx.snapshot {
            val change = port.find(query.propertyId, query.changeId) ?: throw ApiFailure.missing()
            val request = ListChangeOperationsQuery(query.scope, query.propertyId, change.reservationId, query.changeId)
            GetRoomChangeResult(change.reservationId, change.stage, change.blockedReason, change.proposals, queryBus.execute(request))
        }
    }
}
