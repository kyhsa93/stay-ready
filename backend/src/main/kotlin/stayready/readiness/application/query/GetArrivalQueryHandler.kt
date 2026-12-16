package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetArrivalQueryHandler(
    private val port: ArrivalReadPort,
) {
    fun execute(query: GetArrivalQuery): GetArrivalResult {
        query.scope.requireProperty(query.propertyId)
        return port.find(query.propertyId, query.reservationId)
    }
}
