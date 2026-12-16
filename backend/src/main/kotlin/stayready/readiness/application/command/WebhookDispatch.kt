package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.ExternalInbox
import stayready.delivery.application.Subscriber
import stayready.platform.application.GrantRecord
import stayready.platform.application.GrantSource
import stayready.platform.application.HousekeepingRecord
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.NoticeRecord
import stayready.platform.application.NoticeSource
import stayready.platform.application.Snapshot
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.query.PmsSource
import stayready.readiness.application.query.ReservationResult
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate

sealed interface SourceRefresh {
    data object Versioned : SourceRefresh

    data class Booking(
        val current: ReservationResult,
    ) : SourceRefresh

    data class Room(
        val current: HousekeepingRecord,
    ) : SourceRefresh

    data class Grants(
        val current: Snapshot.Complete<GrantRecord>,
    ) : SourceRefresh

    data class Notices(
        val current: Snapshot.Complete<NoticeRecord>,
    ) : SourceRefresh
}

data class ExternalFact(
    val event: Envelope,
    val sourceId: String,
    val reservationId: String?,
    val refresh: SourceRefresh,
)

fun interface ImpactedArrivals {
    fun lockTargets(
        fact: ExternalFact,
        day: LocalDate,
    ): List<String>
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookDispatch(
    private val inbox: ExternalInbox,
    private val checks: CheckStore,
    private val arrivals: ImpactedArrivals,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val pms: PmsSource,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
    private val cancellation: ReservationCancellation? = null,
) {
    fun readinessNext(): Boolean =
        consume(Subscriber.READINESS) { fact, day ->
            for (reservation in arrivals.lockTargets(fact, day)) {
                checks.start(CheckRequest(fact.event.propertyId, reservation, "event"), clock.instant())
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
                    SourceRefresh.Versioned
                }

                event.producer == "pms" -> {
                    val result = pms.reservation(property, source)
                    if (result == ReservationResult.Unknown) return null
                    SourceRefresh.Booking(result)
                }

                event.producer == "housekeeping" -> {
                    SourceRefresh.Room(housekeeping.condition(property, source) ?: return null)
                }

                event.producer == "access" -> {
                    val current = grants.grants(property, requireNotNull(reservation))
                    if (current !is Snapshot.Complete) return null
                    SourceRefresh.Grants(current)
                }

                event.producer == "messaging" -> {
                    val version = requireNotNull(data.version("assignmentVersion"))
                    val current = notices.notices(property, requireNotNull(reservation), version)
                    if (current !is Snapshot.Complete) return null
                    SourceRefresh.Notices(current)
                }

                else -> {
                    return null
                }
            }
        return ExternalFact(event, source, reservation, refresh)
    }
}
