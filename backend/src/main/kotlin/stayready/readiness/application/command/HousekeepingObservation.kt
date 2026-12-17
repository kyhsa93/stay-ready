package stayready.readiness.application.command

import stayready.readiness.domain.Observation
import stayready.readiness.domain.RoomCondition
import stayready.shared.integration.application.HousekeepingRecord

fun HousekeepingRecord.toObservation() =
    Observation(RoomCondition(roomId, cleaned, inspected, outOfService, assigneeId), observedAt, sourceVersion)
