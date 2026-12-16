package stayready.change.application.event

import stayready.platform.application.bus.Event
import java.time.Instant

data class RoomChangeSavedEvent(
    val property: String,
    val reservation: String,
    val changeId: String,
    val at: Instant,
    val kind: String,
    val result: String,
    val reason: String?,
    val operationKey: String?,
) : Event
