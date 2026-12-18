package stayready.reporting.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class ListNotificationsQuery(
    val scope: AccessScope,
    val propertyId: String,
) : Query<ListNotificationsResult>
