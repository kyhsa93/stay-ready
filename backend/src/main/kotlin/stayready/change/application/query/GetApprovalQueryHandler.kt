package stayready.change.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetApprovalQueryHandler(
    private val port: ApprovalReadPort,
) : QueryHandler<GetApprovalQuery, GetApprovalResult> {
    override fun execute(query: GetApprovalQuery): GetApprovalResult {
        query.scope.requireProperty(query.propertyId)
        return port.find(query.propertyId, query.changeId, query.proposalId) ?: throw ApiFailure.missing()
    }
}
