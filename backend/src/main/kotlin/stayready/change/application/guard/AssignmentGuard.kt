package stayready.change.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AssignmentState
import stayready.change.domain.AssignmentBasis
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.change.domain.RoomProposal
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentGuard(
    private val changes: RoomChangeRepository,
    private val assignments: AssignmentState,
    private val mapper: JsonMapper,
) : DispatchGuard {
    internal data class Approved(
        val change: RoomChange,
        val proposal: RoomProposal,
        val basis: AssignmentBasis,
    )

    internal fun approved(command: Command): Approved? {
        val id = command.changeId ?: return null
        val basis = assignments.approved(command.property, command.reservation, id, command.target) ?: return null
        if (basis.cancelled) return null
        val query = RoomChangeFindQuery(command.property, command.reservation, changeId = id)
        val change = changes.findRoomChanges(query).singleOrNull() ?: return null
        if (change.awaitingAssignment != command.target) return null
        val proposal = change.proposals.single { it.id == command.target }
        val body = mapper.readTree(command.json)
        if (command.basis != proposal.version || body.path("proposalId").asString("") != proposal.id ||
            body.path("roomId").asString("") != proposal.room ||
            body.path("checkInDate").asString("") != proposal.checkIn.toString() ||
            body.path("checkOutDate").asString("") != proposal.checkOut.toString() ||
            !body.path("expectedReservationVersion").isIntegralNumber ||
            body.path("expectedReservationVersion").asLong() != proposal.version
        ) {
            return null
        }
        return Approved(change, proposal, basis)
    }

    override fun eligible(command: Command): Boolean {
        if (command.kind != "assignment-change") return true
        val basis = approved(command)?.basis ?: return false
        return basis.samePeriod && basis.reservationVersion == command.basis
    }
}
