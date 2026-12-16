package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.ScheduleChangeNoticeCommand
import stayready.platform.application.bus.CommandBus

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeNoticeWorker(
    private val commandBus: CommandBus,
    private val access: AccessPreparationState,
) {
    fun runNext() = access.prepared().any { commandBus.execute(ScheduleChangeNoticeCommand(it)) }
}
