package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.ExternalInbox
import stayready.delivery.application.Subscriber
import stayready.delivery.application.query.ListPendingWebhooksQuery
import stayready.delivery.application.query.ListPendingWebhooksQueryHandler
import stayready.platform.application.GrantSource
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.NoticeSource
import stayready.platform.application.Snapshot
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.command.RefreshSourceResult
import stayready.readiness.application.event.ArrivalSourceEvent
import stayready.readiness.application.event.ArrivalSourceEventHandler
import stayready.readiness.application.event.ExternalFactEvent
import stayready.readiness.application.event.ReservationCancellationEventHandler
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookDeliveryWorker(
    private val inbox: ExternalInbox,
    private val pending: ListPendingWebhooksQueryHandler,
    private val source: ArrivalSourceEventHandler,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
    private val cancellation: ReservationCancellationEventHandler? = null,
) {
    fun readinessNext(): Boolean =
        consume(Subscriber.READINESS) { fact, day ->
            source.handle(ArrivalSourceEvent(fact, day))
        }

    fun changeNext(apply: (ExternalFactEvent) -> Unit): Boolean = consume(Subscriber.ROOM_CHANGE) { fact, _ -> apply(fact) }

    private fun consume(
        subscriber: Subscriber,
        apply: (ExternalFactEvent, LocalDate) -> Unit,
    ): Boolean {
        for (event in pending.execute(ListPendingWebhooksQuery(subscriber))) {
            val fact = prepare(event) ?: continue
            val consumed =
                inbox.consume(subscriber, event, clock.instant()) { day ->
                    if (cancellation?.handle(fact) != true) apply(fact, day)
                }
            if (consumed) return true
        }
        return false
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
