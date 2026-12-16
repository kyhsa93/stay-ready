package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ApplyFinalCheckCommand
import stayready.change.application.command.ApplyFinalCheckCommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReadinessCheckCompletedEventHandler(
    private val apply: ApplyFinalCheckCommandHandler,
) {
    fun handle(event: ReadinessCheckCompletedEvent) {
        apply.execute(
            ApplyFinalCheckCommand(
                event.propertyId,
                event.reservationId,
                event.checkId,
                event.checkGeneration,
                event.assignmentVersion,
                event.noticeId,
                event.readiness,
                event.reasonCodes,
                event.checkedAt,
            ),
        )
    }
}
