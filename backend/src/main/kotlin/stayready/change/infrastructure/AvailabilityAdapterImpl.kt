package stayready.change.infrastructure

import org.springframework.stereotype.Component
import stayready.change.application.adapter.AvailabilityAdapter
import stayready.change.domain.Availability
import stayready.change.domain.AvailableRoom
import stayready.change.domain.StayRequest
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.Snapshot
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.snapshot
import tools.jackson.databind.json.JsonMapper

@Component
class AvailabilityAdapterImpl(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : AvailabilityAdapter {
    override fun available(request: StayRequest): Availability? {
        val query =
            mapOf(
                "grade" to request.requiredRoomGrade,
                "checkInDate" to request.checkIn.toString(),
                "checkOutDate" to request.checkOut.toString(),
            )
        val rooms =
            client.snapshot(mapper, "pms", request.propertyId, listOf("available-rooms"), query) {
                AvailableRoom(request.propertyId, it.fieldText("roomId"), it.fieldText("grade"), request.checkIn, request.checkOut)
            }
        return when (rooms) {
            is Snapshot.Complete -> Availability(request, rooms.observedAt, rooms.items, true)
            Snapshot.Unknown -> null
        }
    }
}
