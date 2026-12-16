package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.bus.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetCheckQueryHandler(
    private val checks: CheckReadPort,
) : QueryHandler<GetCheckQuery, GetCheckResult> {
    override fun execute(query: GetCheckQuery): GetCheckResult {
        query.scope.requireProperty(query.propertyId)
        return checks.find(query.propertyId, query.reservationId, query.checkId)
    }
}
