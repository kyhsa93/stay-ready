package stayready.readiness.application.adapter

import stayready.platform.application.Snapshot
import java.time.LocalDate

interface PmsAdapter {
    fun arrivals(
        propertyId: String,
        arrivalDate: LocalDate,
    ): Snapshot<Arrival>

    fun reservation(
        propertyId: String,
        reservationId: String,
    ): GetReservationResult
}
