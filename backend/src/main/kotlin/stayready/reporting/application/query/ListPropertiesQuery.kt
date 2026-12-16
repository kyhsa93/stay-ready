package stayready.reporting.application.query

import stayready.platform.application.AccessScope

data class ListPropertiesQuery(
    val scope: AccessScope,
    val cursor: String?,
    val limit: Int,
)
