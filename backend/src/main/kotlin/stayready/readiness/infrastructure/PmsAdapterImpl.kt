package stayready.readiness.infrastructure

import org.springframework.stereotype.Component
import stayready.readiness.application.adapter.Arrival
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.domain.Observation
import stayready.readiness.domain.Reservation
import stayready.readiness.domain.RoomPeriod
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.decode
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.rows
import stayready.shared.http.application.snapshot
import stayready.shared.http.application.version
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate

@Component
class PmsAdapterImpl(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : PmsAdapter {
    override fun arrivals(
        propertyId: String,
        arrivalDate: LocalDate,
    ) = client.snapshot(mapper, "pms", propertyId, listOf("reservations"), mapOf("arrivalDate" to arrivalDate.toString()), ::arrival)

    override fun reservation(
        propertyId: String,
        reservationId: String,
    ): GetReservationResult {
        val response = client.exchange("pms", propertyId, listOf("reservations", reservationId)) ?: return GetReservationResult.Unknown
        if (response.status == 404) return GetReservationResult.Missing
        return response.decode(mapper) {
            val summary = arrival(it)
            require(summary.id == reservationId)
            val reservation =
                Reservation(
                    summary.id,
                    summary.status,
                    summary.reservationVersion,
                    summary.checkInAt,
                    summary.checkOutDate,
                    summary.requiredRoomGrade,
                    it.version("assignmentVersion"),
                    it.rows("assignments", ::period),
                    it.rows("overlaps", ::period),
                )
            GetReservationResult.Found(Observation(reservation, Instant.parse(it.fieldText("observedAt")), it.version("sourceVersion")))
        } ?: GetReservationResult.Unknown
    }

    private fun arrival(node: JsonNode) =
        Arrival(
            node.fieldText("id"),
            node.fieldText("status").also { require(it == "confirmed" || it == "cancelled") },
            requireNotNull(node.version("reservationVersion")),
            Instant.parse(node.fieldText("checkInAt")),
            LocalDate.parse(node.fieldText("checkOutDate")),
            node.fieldText("requiredRoomGrade"),
        )

    private fun period(node: JsonNode) =
        RoomPeriod(
            node.fieldText("roomId"),
            LocalDate.parse(node.fieldText("startsOn")),
            LocalDate.parse(node.fieldText("endsOn")),
        ).also { require(it.startsOn < it.endsOn) }
}
