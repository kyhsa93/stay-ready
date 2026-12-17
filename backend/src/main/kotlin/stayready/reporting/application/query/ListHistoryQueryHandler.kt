package stayready.reporting.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.util.Base64

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListHistoryQueryHandler(
    private val history: HistoryReadPort,
    private val tx: Transactions,
) : QueryHandler<ListHistoryQuery, ListHistoryResult> {
    override fun execute(query: ListHistoryQuery): ListHistoryResult {
        val (scope, property, reservation, cursor, limit) = query
        scope.requireProperty(property)
        if (limit !in 1..100) throw ApiFailure(400, "invalid-parameter", "limit은 1부터 100까지입니다.")
        val after = cursor?.let(::decode)
        return tx.snapshot {
            if (!history.exists(property, reservation)) throw ApiFailure.missing()
            val records = history.page(property, reservation, after, limit + 1)
            val page = records.take(limit)
            val next = if (records.size > limit) encode(page.last().id) else null
            ListHistoryResult(page.map { it.item }, next)
        }
    }

    private fun encode(id: Long) = Base64.getUrlEncoder().withoutPadding().encodeToString("history:$id".toByteArray())

    private fun decode(cursor: String): Long {
        val id =
            try {
                Base64
                    .getUrlDecoder()
                    .decode(cursor)
                    .decodeToString()
                    .removePrefix("history:")
                    .toLongOrNull()
            } catch (_: IllegalArgumentException) {
                null
            }
        if (id == null || id <= 0 || cursor != encode(id)) throw ApiFailure(400, "invalid-parameter", "이력 커서를 확인하세요.")
        return id
    }
}
