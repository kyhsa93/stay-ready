package stayready.reporting.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class ListPropertiesQuery(
    val scope: AccessScope,
    val cursor: String?,
    val limit: Int,
) : Query<ListPropertiesResult>
