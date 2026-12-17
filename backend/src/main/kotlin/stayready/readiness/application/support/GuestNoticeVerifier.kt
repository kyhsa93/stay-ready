package stayready.readiness.application.support

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Command
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.command.NoticeState
import stayready.readiness.application.command.toGrantObservation
import stayready.readiness.application.command.toNoticeObservation
import stayready.readiness.application.command.toObservation
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import stayready.shared.integration.application.GrantSource
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.application.NoticeSource
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GuestNoticeVerifier(
    private val state: NoticeState,
    private val clock: Clock,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
) {
    private val policy = ReadinessPolicy()

    fun ready(
        command: Command,
        grantId: String?,
        key: String?,
        retry: Boolean,
    ): Boolean {
        val property = command.property
        val reservation = command.reservation
        val version = command.basis
        val booking = (pms.reservation(property, reservation) as? GetReservationResult.Found)?.observation ?: return false
        val room =
            booking.value.assignments
                .firstOrNull()
                ?.roomId
        if (booking.value.assignmentVersion != version || room != command.target) return false
        val zone = state.currentZone(command, booking.value.reservationVersion) ?: return false
        val evidence =
            ReadinessEvidence(
                booking,
                housekeeping.condition(property, command.target)?.toObservation(),
                grants.grants(property, reservation).toGrantObservation(),
                notices.notices(property, reservation, version).toNoticeObservation(),
            )
        if (!policy.assess(evidence, clock.instant(), zone).onlyNoticeMissing()) return false
        val entries = evidence.notices?.value ?: return false
        if (grantId != null && evidence.grants?.value?.any {
                it.grantId == grantId && it.roomId == command.target && it.assignmentVersion == version && it.status == "active"
            } != true
        ) {
            return false
        }
        if (!retry) return entries.isEmpty()
        val previous = entries.singleOrNull() ?: return false
        return previous.operationKey == key && previous.roomId == command.target && previous.assignmentVersion == version &&
            previous.status == "failed" && previous.retryable == true
    }
}
