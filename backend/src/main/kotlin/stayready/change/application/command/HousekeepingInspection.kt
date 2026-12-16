package stayready.change.application.command

import stayready.change.domain.RoomInspection
import stayready.platform.application.HousekeepingRecord

fun HousekeepingRecord.toInspection() = RoomInspection(propertyId, roomId, observedAt, cleaned, inspected, outOfService)
