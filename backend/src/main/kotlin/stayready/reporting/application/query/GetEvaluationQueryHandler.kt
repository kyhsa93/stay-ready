package stayready.reporting.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetEvaluationQueryHandler(
    private val reports: EvaluationReadPort,
    private val tx: Transactions,
) : QueryHandler<GetEvaluationQuery, GetEvaluationResult> {
    override fun execute(query: GetEvaluationQuery): GetEvaluationResult =
        tx.snapshot {
            val id = query.runId
            query.scope.requireRun(reports.properties(id))
            val size = reports.sampleSize(id) ?: throw ApiFailure.missing()
            GetEvaluationResult(id, size, reports.comparisons(id), reports.cases(id))
        }
}
