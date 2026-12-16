package stayready.change.application.query

import stayready.change.domain.Availability
import stayready.change.domain.StayRequest

fun interface AvailabilitySource {
    fun available(request: StayRequest): Availability?
}
