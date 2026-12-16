package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.PrepareRoomAccessCommand
import stayready.change.application.command.PrepareRoomAccessCommandHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AccessPreparationWorker(
    private val prepare: PrepareRoomAccessCommandHandler,
    private val revocations: GrantReviewWorker,
    private val clock: Clock,
) {
    fun runNext() = revocations.runNext { prepare.execute(PrepareRoomAccessCommand(it, clock.instant())) }
}
