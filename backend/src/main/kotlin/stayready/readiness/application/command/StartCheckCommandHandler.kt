package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class StartCheckCommandHandler(
    private val store: CheckStore,
    private val clock: Clock,
) {
    fun execute(command: StartCheckCommand): StartCheckResult {
        require(command.trigger in setOf("manual", "scheduled", "event", "final"))
        require((command.trigger == "manual") == (command.key != null))
        require(command.batchId == null || command.trigger == "scheduled")
        return store.start(command, command.requestedAt ?: clock.instant())
    }
}
