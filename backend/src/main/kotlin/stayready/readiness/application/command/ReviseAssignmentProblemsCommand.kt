package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent
import stayready.readiness.domain.OpenProblem
import stayready.shared.cqrs.application.Command

data class ReviseAssignmentProblemsCommand(
    val check: CheckCompletedEvent,
) : Command<OpenProblem?>
