package stayready.change.application.command

import stayready.change.domain.RoomInspection
import stayready.shared.integration.application.HousekeepingRecord

fun HousekeepingRecord.toInspection() = RoomInspection(propertyId, roomId, observedAt, cleaned, inspected, outOfService)
