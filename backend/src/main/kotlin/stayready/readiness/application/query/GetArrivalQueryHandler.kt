package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.bus.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetArrivalQueryHandler(
    private val port: ArrivalReadPort,
) : QueryHandler<GetArrivalQuery, GetArrivalResult> {
    override fun execute(query: GetArrivalQuery): GetArrivalResult {
        query.scope.requireProperty(query.propertyId)
        return port.find(query.propertyId, query.reservationId).result()
    }
}
