package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent

data class ReviseAssignmentProblemsCommand(
    val check: CheckCompletedEvent,
)
