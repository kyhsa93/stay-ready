package stayready.readiness.application.command

import stayready.platform.application.HousekeepingRecord
import stayready.readiness.domain.Observation
import stayready.readiness.domain.RoomCondition

fun HousekeepingRecord.toObservation() =
    Observation(RoomCondition(roomId, cleaned, inspected, outOfService, assigneeId), observedAt, sourceVersion)
