package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.PropertyReadPort
import stayready.reporting.application.query.PropertySummary
import stayready.shared.security.application.AccessScope

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcPropertyListing(
    jdbc: JdbcTemplate,
) : PropertyReadPort {
    private val query = NamedParameterJdbcTemplate(jdbc)

    override fun allowed(scope: AccessScope): List<PropertySummary> {
        if (scope.properties.isEmpty()) return emptyList()
        return query.query(
            "SELECT property_id,name,time_zone FROM property WHERE property_id IN (:ids) ORDER BY property_id",
            mapOf("ids" to scope.properties),
        ) { row, _ -> PropertySummary(row.getString("property_id"), row.getString("name"), row.getString("time_zone")) }
    }
}
