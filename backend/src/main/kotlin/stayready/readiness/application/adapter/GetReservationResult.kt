package stayready.readiness.application.adapter

import stayready.readiness.domain.Observation
import stayready.readiness.domain.Reservation

sealed interface GetReservationResult {
    data class Found(
        val observation: Observation<Reservation>,
    ) : GetReservationResult

    data object Missing : GetReservationResult

    data object Unknown : GetReservationResult
}
