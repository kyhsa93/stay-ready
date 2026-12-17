package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GetReadinessSummaryQueryHandler(
    private val arrivals: DailyArrivalReadPort,
    private val tx: Transactions,
    private val clock: Clock,
) : QueryHandler<GetReadinessSummaryQuery, GetReadinessSummaryResult> {
    override fun execute(query: GetReadinessSummaryQuery): GetReadinessSummaryResult {
        val propertyId = query.propertyId
        query.scope.requireProperty(propertyId)
        return tx.snapshot {
            val now = clock.instant()
            val zone = arrivals.timeZone(propertyId) ?: throw ApiFailure.missing()
            val date = BusinessDay.at(now, zone).date
            var total = 0
            var ready = 0
            var urgent = 0
            arrivals.findAll(propertyId, date).forEach {
                val status = it.status(now)
                total++
                if (status.readiness == "ready") ready++
                if (status.priority == "urgent") urgent++
            }
            GetReadinessSummaryResult(date, now, total, ready, total - ready, urgent)
        }
    }
}
