package stayready.readiness.infrastructure

import org.springframework.stereotype.Component
import stayready.platform.application.ServiceClient
import stayready.platform.application.decode
import stayready.platform.application.fieldText
import stayready.platform.application.rows
import stayready.platform.application.snapshot
import stayready.platform.application.version
import stayready.readiness.application.query.Arrival
import stayready.readiness.application.query.PmsSource
import stayready.readiness.application.query.ReservationResult
import stayready.readiness.domain.Observation
import stayready.readiness.domain.Reservation
import stayready.readiness.domain.RoomPeriod
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate

@Component
class HttpPmsSource(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : PmsSource {
    override fun arrivals(
        propertyId: String,
        arrivalDate: LocalDate,
    ) = client.snapshot(mapper, "pms", propertyId, listOf("reservations"), mapOf("arrivalDate" to arrivalDate.toString()), ::arrival)

    override fun reservation(
        propertyId: String,
        reservationId: String,
    ): ReservationResult {
        val response = client.exchange("pms", propertyId, listOf("reservations", reservationId)) ?: return ReservationResult.Unknown
        if (response.status == 404) return ReservationResult.Missing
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
            ReservationResult.Found(Observation(reservation, Instant.parse(it.fieldText("observedAt")), it.version("sourceVersion")))
        } ?: ReservationResult.Unknown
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
