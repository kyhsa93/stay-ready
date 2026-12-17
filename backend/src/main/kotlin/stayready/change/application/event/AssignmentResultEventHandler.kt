package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ResolveAssignmentCommand
import stayready.change.application.guard.AssignmentGuard
import stayready.change.domain.AssignmentResult
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.version
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentResultEventHandler(
    private val commandBus: CommandBus,
    private val guard: AssignmentGuard,
    private val mapper: JsonMapper,
) : EventHandler<OperationRecordedEvent> {
    override fun handle(event: OperationRecordedEvent) {
        val (attempt, outcome, at) = event
        val command = attempt.command
        if (command.kind != "assignment-change" || outcome.status !in setOf("succeeded", "permanent-failure")) return
        val (change, proposal, basis) = guard.approved(command) ?: return
        val result =
            when {
                outcome.status == "succeeded" -> {
                    val receipt = mapper.readTree(requireNotNull(outcome.resultJson))
                    if (receipt.fieldText("roomId") != proposal.room) return
                    basis
                        .confirm(
                            proposal,
                            requireNotNull(receipt.version("reservationVersion")),
                            requireNotNull(receipt.version("assignmentVersion")),
                        )
                }

                outcome.reason == "operation-conflict" -> {
                    AssignmentResult.Conflict
                }

                else -> {
                    AssignmentResult.Held(outcome.reason ?: "permanent-failure")
                }
            }
        commandBus.execute(
            ResolveAssignmentCommand(change.property, change.reservation, change.id, proposal.id, result, attempt.key, outcome.reason, at),
        )
    }
}
