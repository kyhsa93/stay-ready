package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.readiness.application.command.ImpactedArrivalLock
import stayready.readiness.application.command.RefreshSourceResult
import stayready.readiness.application.event.ExternalFactEvent
import java.time.LocalDate

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcImpactedArrivals(
    private val jdbc: JdbcTemplate,
) : ImpactedArrivalLock {
    override fun lockTargets(
        fact: ExternalFactEvent,
        day: LocalDate,
    ): List<String> {
        val property = fact.event.propertyId
        if (fact.event.producer == "housekeeping") {
            return jdbc
                .queryForList(
                    "SELECT reservation_id FROM arrival WHERE property_id=? AND check_in_date=? AND room_id=? " +
                        "AND reservation_status='confirmed' ORDER BY reservation_id FOR UPDATE",
                    String::class.java,
                    property,
                    day,
                    fact.sourceId,
                ).requireNoNulls()
        }
        if (fact.event.producer == "pms" && fact.refresh == RefreshSourceResult.Versioned) {
            return jdbc
                .queryForList(
                    "SELECT reservation_id FROM arrival WHERE property_id=? AND reservation_id=? AND reservation_status='confirmed' " +
                        "AND reservation_version<=CAST(JSON_UNQUOTE(JSON_EXTRACT(?,'$.data.reservationVersion')) AS SIGNED) FOR UPDATE",
                    String::class.java,
                    property,
                    requireNotNull(fact.reservationId),
                    fact.event.json,
                ).requireNoNulls()
        }
        return jdbc
            .queryForList(
                "SELECT reservation_id FROM arrival WHERE property_id=? AND reservation_id=? AND reservation_status='confirmed' FOR UPDATE",
                String::class.java,
                property,
                requireNotNull(fact.reservationId),
            ).requireNoNulls()
    }
}
