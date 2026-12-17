package stayready.reporting.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class ListPropertiesQuery(
    val scope: AccessScope,
    val cursor: String?,
    val limit: Int,
) : Query<ListPropertiesResult>
