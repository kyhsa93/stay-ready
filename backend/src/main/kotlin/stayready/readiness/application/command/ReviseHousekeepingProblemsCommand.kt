package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent

data class ReviseHousekeepingProblemsCommand(
    val check: CheckCompletedEvent,
)
