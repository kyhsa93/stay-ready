package stayready.readiness.application.command

import stayready.platform.application.bus.Command
import stayready.readiness.application.event.CheckCompletedEvent
import stayready.readiness.domain.OpenProblem

data class ReviseAssignmentProblemsCommand(
    val check: CheckCompletedEvent,
) : Command<OpenProblem?>
