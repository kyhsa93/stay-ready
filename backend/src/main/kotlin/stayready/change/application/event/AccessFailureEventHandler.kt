package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.FailRoomAccessCommand
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AccessFailureEventHandler(
    private val commandBus: CommandBus,
    private val access: AccessPreparationState,
) : EventHandler<OperationRecordedEvent> {
    override fun handle(event: OperationRecordedEvent) {
        val (attempt, outcome, at) = event
        val command = attempt.command
        if (command.kind != "access-grant" || outcome.status != "permanent-failure") return
        val id = command.changeId ?: return
        if (!event.accepted) {
            val review = access.find(id)?.review ?: return
            if (review.room != command.target || review.version != command.basis) return
        }
        commandBus.execute(
            FailRoomAccessCommand(
                command.property,
                command.reservation,
                id,
                command.basis,
                command.target,
                outcome.reason ?: "permanent-failure",
                at,
            ),
        )
    }
}
