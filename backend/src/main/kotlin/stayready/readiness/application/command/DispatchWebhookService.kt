package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.ExternalInbox
import stayready.delivery.application.Subscriber
import stayready.platform.application.GrantSource
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.NoticeSource
import stayready.platform.application.Snapshot
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.query.GetReservationResult
import stayready.readiness.application.query.ImpactedArrivalQuery
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class DispatchWebhookService(
    private val inbox: ExternalInbox,
    private val checks: CheckStore,
    private val arrivals: ImpactedArrivalQuery,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
    private val cancellation: CancelReservationService? = null,
) {
    fun readinessNext(): Boolean =
        consume(Subscriber.READINESS) { fact, day ->
            for (reservation in arrivals.lockTargets(fact, day)) {
                checks.start(StartCheckCommand(fact.event.propertyId, reservation, "event"), clock.instant())
            }
        }

    fun changeNext(apply: (ExternalFact) -> Unit): Boolean = consume(Subscriber.ROOM_CHANGE) { fact, _ -> apply(fact) }

    private fun consume(
        subscriber: Subscriber,
        apply: (ExternalFact, LocalDate) -> Unit,
    ): Boolean {
        for (event in inbox.pending(subscriber)) {
            val fact = prepare(event) ?: continue
            val consumed =
                inbox.consume(subscriber, event, clock.instant()) { day ->
                    if (cancellation?.handle(fact) != true) apply(fact, day)
                }
            if (consumed) return true
        }
        return false
    }

    private fun prepare(event: Envelope): ExternalFact? {
        val root = mapper.readTree(event.json)
        val source = root.fieldText("sourceId")
        val data = root.required("data")
        val reservation = if (event.producer == "housekeeping") null else data.fieldText("reservationId")
        val property = event.propertyId
        val refresh =
            when {
                root.version("sourceVersion") != null -> {
                    RefreshSourceResult.Versioned
                }

                event.producer == "pms" -> {
                    val result = pms.reservation(property, source)
                    if (result == GetReservationResult.Unknown) return null
                    RefreshSourceResult.Booking(result)
                }

                event.producer == "housekeeping" -> {
                    RefreshSourceResult.Room(housekeeping.condition(property, source) ?: return null)
                }

                event.producer == "access" -> {
                    val current = grants.grants(property, requireNotNull(reservation))
                    if (current !is Snapshot.Complete) return null
                    RefreshSourceResult.Grants(current)
                }

                event.producer == "messaging" -> {
                    val version = requireNotNull(data.version("assignmentVersion"))
                    val current = notices.notices(property, requireNotNull(reservation), version)
                    if (current !is Snapshot.Complete) return null
                    RefreshSourceResult.Notices(current)
                }

                else -> {
                    return null
                }
            }
        return ExternalFact(event, source, reservation, refresh)
    }
}
