package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.ExternalInbox
import stayready.delivery.application.Subscriber
import stayready.delivery.application.query.ListPendingWebhooksQuery
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.command.RefreshSourceResult
import stayready.readiness.application.event.ArrivalSourceEvent
import stayready.readiness.application.event.CancellationDetectedEvent
import stayready.readiness.application.event.ExternalFactEvent
import stayready.shared.cqrs.application.EventBus
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.http.application.Snapshot
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.version
import stayready.shared.integration.application.GrantSource
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.application.NoticeSource
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookDeliveryWorker(
    private val inbox: ExternalInbox,
    private val queryBus: QueryBus,
    private val eventBus: EventBus,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
) {
    fun readinessNext(): Boolean =
        consume(Subscriber.READINESS) { fact, day ->
            eventBus.publish(ArrivalSourceEvent(fact, day))
        }

    fun changeNext(): Boolean = consume(Subscriber.ROOM_CHANGE) { fact, _ -> eventBus.publish(fact) }

    private fun consume(
        subscriber: Subscriber,
        apply: (ExternalFactEvent, LocalDate) -> Unit,
    ): Boolean {
        val now = clock.instant()
        var after: Envelope? = null
        while (true) {
            val page = queryBus.execute(ListPendingWebhooksQuery(subscriber, now, after))
            after = page.lastOrNull() ?: return false
            for (event in page) {
                val fact = prepare(event) ?: continue
                val consumed =
                    inbox.consume(subscriber, event, clock.instant()) { day ->
                        val detected = cancellation(fact)
                        if (detected != null) eventBus.publish(detected) else apply(fact, day)
                    }
                if (consumed) return true
            }
        }
    }

    private fun cancellation(event: ExternalFactEvent): CancellationDetectedEvent? {
        if (event.event.producer != "pms") return null
        val version =
            when (val refresh = event.refresh) {
                RefreshSourceResult.Versioned -> {
                    if (event.event.eventType != "ReservationCancelled") return null
                    requireNotNull(mapper.readTree(event.event.json).required("data").version("reservationVersion"))
                }

                is RefreshSourceResult.Booking -> {
                    val booking = (refresh.current as? GetReservationResult.Found)?.observation?.value ?: return null
                    if (booking.status != "cancelled") return null
                    booking.reservationVersion
                }

                else -> {
                    return null
                }
            }
        return CancellationDetectedEvent(event.event.propertyId, requireNotNull(event.reservationId), version)
    }

    private fun prepare(event: Envelope): ExternalFactEvent? {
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
        return ExternalFactEvent(event, source, reservation, refresh)
    }
}
