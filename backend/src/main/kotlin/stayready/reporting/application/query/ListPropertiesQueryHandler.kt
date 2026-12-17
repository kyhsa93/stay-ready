package stayready.reporting.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.security.application.ApiFailure
import java.util.Base64

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListPropertiesQueryHandler(
    private val port: PropertyReadPort,
) : QueryHandler<ListPropertiesQuery, ListPropertiesResult> {
    override fun execute(query: ListPropertiesQuery): ListPropertiesResult {
        val (scope, cursor, limit) = query
        if (limit !in 1..100) throw ApiFailure(400, "invalid-parameter", "limit은 1부터 100까지입니다.")
        val rows = port.allowed(scope)
        val start =
            if (cursor == null) {
                0
            } else {
                val index = rows.indexOfFirst { token(it) == cursor }
                if (index < 0) throw ApiFailure(400, "invalid-parameter", "지점 목록 커서를 확인하세요.")
                index + 1
            }
        val items = rows.drop(start).take(limit)
        return ListPropertiesResult(items, if (start + items.size < rows.size) token(items.last()) else null)
    }

    private fun token(item: PropertySummary) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("properties:" + item.id)
                .toByteArray(),
        )
}
