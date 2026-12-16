package stayready.reporting.application.query

import stayready.platform.application.AccessScope

fun interface PropertyReadPort {
    fun allowed(scope: AccessScope): List<PropertySummary>
}
