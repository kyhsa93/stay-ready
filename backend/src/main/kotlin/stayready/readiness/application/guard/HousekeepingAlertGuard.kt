package stayready.readiness.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.readiness.application.command.HousekeepingDelays
import stayready.shared.http.application.fieldText
import stayready.shared.integration.application.HousekeepingSource
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class HousekeepingAlertGuard(
    private val delays: HousekeepingDelays,
    private val housekeeping: HousekeepingSource,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : DispatchGuard {
    override fun prepare(attempt: Attempt): Boolean {
        val command = attempt.command
        if (command.kind != "housekeeping-alert") return true
        val room = mapper.readTree(command.json).fieldText("roomId")
        val state = housekeeping.condition(command.property, room) ?: return false
        val now = clock.instant()
        return state.roomId == room && state.propertyId == command.property &&
            !state.outOfService && (!state.cleaned || !state.inspected) &&
            !state.assigneeId.isNullOrBlank() && state.observedAt <= now && state.observedAt > now.minusSeconds(120)
    }

    override fun eligible(command: Command): Boolean {
        if (command.kind != "housekeeping-alert") return true
        val body = mapper.readTree(command.json)
        return delays
            .current(
                command.property,
                command.reservation,
                body.fieldText("problemId"),
                body.fieldText("roomId"),
                body.fieldText("priority"),
            )
    }
}
