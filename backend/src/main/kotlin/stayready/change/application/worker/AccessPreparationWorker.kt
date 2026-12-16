package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.PrepareRoomAccessCommand
import stayready.platform.application.bus.CommandBus
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AccessPreparationWorker(
    private val commandBus: CommandBus,
    private val revocations: GrantReviewWorker,
    private val clock: Clock,
) {
    fun runNext() = revocations.runNext { commandBus.execute(PrepareRoomAccessCommand(it, clock.instant())) }
}
