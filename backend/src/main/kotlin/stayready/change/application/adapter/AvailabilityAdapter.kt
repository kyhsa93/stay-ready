package stayready.change.application.adapter

import stayready.change.domain.Availability
import stayready.change.domain.StayRequest

fun interface AvailabilityAdapter {
    fun available(request: StayRequest): Availability?
}
