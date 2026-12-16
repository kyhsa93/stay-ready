package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.query.ChangeProposal
import stayready.change.application.query.RoomChangeOverview
import stayready.change.application.query.RoomChangeReadPort

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcChangeDetails(
    private val jdbc: JdbcTemplate,
) : RoomChangeReadPort {
    override fun find(
        propertyId: String,
        changeId: String,
    ): RoomChangeOverview? {
        val (reservation, stage, reason) =
            jdbc
                .query(
                    "SELECT reservation_id,stage,blocked_reason FROM change_case WHERE property_id=? AND change_id=?",
                    { row, _ -> Triple(row.getString(1), row.getString(2), row.getString(3)) },
                    propertyId,
                    changeId,
                ).singleOrNull() ?: return null
        val proposals =
            jdbc.query(
                "SELECT proposal_id,room_id,room_label,expected_reservation_version,status FROM room_proposal " +
                    "WHERE change_id=? ORDER BY proposed_at,proposal_id",
                { row, _ -> ChangeProposal(row.getString(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5)) },
                changeId,
            )
        return RoomChangeOverview(
            reservation,
            stage,
            reason,
            proposals,
        )
    }
}
