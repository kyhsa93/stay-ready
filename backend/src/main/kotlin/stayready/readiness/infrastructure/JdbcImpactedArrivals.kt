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
                        "AND reservation_status='confirmed' ORDER BY reservation_id",
                    String::class.java,
                    property,
                    day,
                    fact.sourceId,
                ).requireNoNulls()
                .filter { reservation ->
                    jdbc
                        .queryForList(
                            "SELECT 1 FROM arrival WHERE property_id=? AND reservation_id=? AND check_in_date=? " +
                                "AND room_id=? AND reservation_status='confirmed' FOR UPDATE",
                            Int::class.java,
                            property,
                            reservation,
                            day,
                            fact.sourceId,
                        ).isNotEmpty()
                }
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
        val reservation = requireNotNull(fact.reservationId)
        val targets =
            jdbc
                .queryForList(
                    "SELECT reservation_id FROM arrival WHERE property_id=? AND reservation_id=? AND reservation_status='confirmed' FOR UPDATE",
                    String::class.java,
                    property,
                    reservation,
                ).requireNoNulls()
        if (targets.isEmpty() || fact.event.eventType !in setOf("GuestNoticeDispatched", "AccessGrantPrepared")) return targets
        val pending =
            jdbc.queryForList(
                "SELECT c.notice_id FROM readiness_check c IGNORE INDEX (readiness_pending) " +
                    "JOIN arrival a USING(property_id,reservation_id) " +
                    "WHERE c.property_id=? AND c.reservation_id=? AND c.assignment_version=a.assignment_version " +
                    "AND c.trigger_kind='final' AND c.status='pending' FOR UPDATE",
                String::class.java,
                property,
                reservation,
            )
        if (pending.isEmpty()) return targets
        if (fact.event.producer == "messaging") return if (fact.sourceId in pending) emptyList() else targets
        val confirmed =
            jdbc.queryForList(
                "SELECT o.operation_key FROM operation o JOIN arrival a USING(property_id,reservation_id) " +
                    "WHERE o.property_id=? AND o.reservation_id=? AND o.kind='access-grant' AND o.status='succeeded' " +
                    "AND o.basis_version=a.assignment_version AND o.operation_key=JSON_UNQUOTE(JSON_EXTRACT(?,'$.data.operationKey')) " +
                    "AND o.result_json->>'$.grantId'=? FOR UPDATE",
                String::class.java,
                property,
                reservation,
                fact.event.json,
                fact.sourceId,
            )
        return if (confirmed.isEmpty()) targets else emptyList()
    }
}
