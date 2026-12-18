package stayready.change.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.RecoveryState
import stayready.change.application.support.GrantReviewSources
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.shared.http.application.fieldText
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RevocationGuard(
    private val reviews: GrantReviewSources,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val recovery: RecoveryState? = null,
) : DispatchGuard {
    private fun current(command: Command) =
        command.changeId?.let(reviews::find)?.takeIf {
            it.property == command.property && it.reservation == command.reservation
        } ?: recovery
            ?.current(command.property, command.reservation, clock.instant())
            ?.takeIf {
                it.recovered && it.review.changeId == command.changeId && command.target in it.revocations
            }?.review

    override fun prepare(attempt: Attempt): Boolean {
        val command = attempt.command
        if (command.kind != "access-revocation") return true
        val review = current(command) ?: return false
        if (command.generation != null && command.generation != review.generation) return false
        val evidence = reviews.collect(review)
        val room = mapper.readTree(command.json).fieldText("roomId")
        return review.targets(evidence, clock.instant())?.any {
            it.id == command.target && it.version == command.basis && it.room == room
        } == true
    }

    override fun eligible(command: Command): Boolean {
        if (command.kind != "access-revocation") return true
        val room = mapper.readTree(command.json).fieldText("roomId")
        return current(command)?.needsRevocation(command.basis, room) == true
    }
}
