package stayready.change.application

import stayready.change.domain.Availability
import stayready.change.domain.StayRequest

fun interface AvailabilitySource {
    fun available(request: StayRequest): Availability?
}
