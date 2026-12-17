package stayready.readiness.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Clock
import java.util.Base64

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListArrivalsQueryHandler(
    private val arrivals: DailyArrivalReadPort,
    private val tx: Transactions,
    private val clock: Clock,
) : QueryHandler<ListArrivalsQuery, ListArrivalsResult> {
    override fun execute(query: ListArrivalsQuery): ListArrivalsResult {
        val (scope, propertyId, priority, readiness, cursor, limit) = query
        scope.requireProperty(propertyId)
        if (limit !in 1..100 || priority !in setOf(null, "normal", "urgent", "watch") || readiness !in setOf(null, "ready", "not-ready")) {
            throw ApiFailure(400, "invalid-parameter", "입실 목록 필터와 limit을 확인하세요.")
        }
        return tx.snapshot {
            val now = clock.instant()
            val zone = arrivals.timeZone(propertyId) ?: throw ApiFailure.missing()
            val date = BusinessDay.at(now, zone).date
            val rows = arrivals.findAll(propertyId, date).map { it.status(now) }
            val prefix = "arrivals:$date:$priority:$readiness:${propertyId.length}:$propertyId:"

            fun token(row: DailyArrivalStatus): String {
                val key = "$prefix${row.checkInAt}:${row.reservationId}"
                return Base64.getUrlEncoder().withoutPadding().encodeToString(key.toByteArray())
            }
            val start =
                if (cursor == null) {
                    0
                } else {
                    val anchor = rows.indexOfFirst { token(it) == cursor }
                    if (anchor < 0) throw ApiFailure(400, "invalid-parameter", "입실 목록 커서를 확인하세요.")
                    anchor + 1
                }
            val page =
                rows
                    .asSequence()
                    .drop(start)
                    .filter { priority == null || it.priority == priority }
                    .filter { readiness == null || it.readiness == readiness }
                    .take(limit + 1)
                    .toList()
            ListArrivalsResult(page.take(limit), if (page.size > limit) token(page[limit - 1]) else null)
        }
    }
}
