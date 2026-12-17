package stayready.reporting.application.query

import stayready.shared.security.application.AccessScope

fun interface PropertyReadPort {
    fun allowed(scope: AccessScope): List<PropertySummary>
}
