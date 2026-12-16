package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.ApiFailure
import stayready.platform.application.bus.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetBatchQueryHandler(
    private val batches: BatchReadPort,
) : QueryHandler<GetBatchQuery, GetBatchResult> {
    override fun execute(query: GetBatchQuery): GetBatchResult {
        query.scope.requireProperty(query.propertyId)
        return batches.find(query.propertyId, query.checkId) ?: throw ApiFailure.missing()
    }
}
