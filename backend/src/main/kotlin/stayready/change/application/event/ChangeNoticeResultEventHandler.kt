package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.FinishChangeNoticeCommand
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeNoticeResultEventHandler(
    private val commandBus: CommandBus,
    private val access: AccessPreparationState,
) : EventHandler<OperationRecordedEvent> {
    override fun handle(event: OperationRecordedEvent) {
        val (attempt, outcome, at) = event
        val command = attempt.command
        if (command.kind != "guest-notice" || command.changeId == null || outcome.status !in setOf("succeeded", "permanent-failure")) return
        val plan = access.prepared().singleOrNull { it.review.changeId == command.changeId } ?: return
        commandBus.execute(FinishChangeNoticeCommand(plan.review, attempt.key, outcome.reason, at))
    }
}
