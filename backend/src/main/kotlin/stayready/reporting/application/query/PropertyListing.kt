package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonProperty
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import java.util.Base64

data class PropertySummary(
    val id: String,
    val name: String,
    val timeZone: String,
)

data class PropertyPage(
    @get:JsonProperty("items") val properties: List<PropertySummary>,
    val nextCursor: String?,
)

fun interface PropertyListing {
    fun allowed(scope: AccessScope): List<PropertySummary>

    fun page(
        scope: AccessScope,
        cursor: String?,
        limit: Int,
    ): PropertyPage {
        if (limit !in 1..100) throw ApiFailure(400, "invalid-parameter", "limit은 1부터 100까지입니다.")
        val rows = allowed(scope)
        val start =
            if (cursor == null) {
                0
            } else {
                val index = rows.indexOfFirst { token(it) == cursor }
                if (index < 0) throw ApiFailure(400, "invalid-parameter", "지점 목록 커서를 확인하세요.")
                index + 1
            }
        val items = rows.drop(start).take(limit)
        return PropertyPage(items, if (start + items.size < rows.size) token(items.last()) else null)
    }

    private fun token(item: PropertySummary) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("properties:" + item.id)
                .toByteArray(),
        )
}
