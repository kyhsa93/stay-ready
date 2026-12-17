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
            val rows = arrivals.findAll(propertyId, date).map { it.status(now) }
            val ready = rows.count { it.readiness == "ready" }
            val urgent = rows.count { it.priority == "urgent" }
            GetReadinessSummaryResult(date, now, rows.size, ready, rows.size - ready, urgent)
        }
    }
}
