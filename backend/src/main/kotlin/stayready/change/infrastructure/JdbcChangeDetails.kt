package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.query.ChangeProposal
import stayready.change.application.query.GetRoomChangeResult
import stayready.change.application.query.RoomChangeQuery
import stayready.dispatch.application.query.ChangeOperationQuery
import stayready.platform.application.ApiFailure
import stayready.platform.application.Transactions

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcChangeDetails(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
    private val operations: ChangeOperationQuery,
) : RoomChangeQuery {
    override fun find(
        propertyId: String,
        changeId: String,
    ): GetRoomChangeResult =
        tx.snapshot {
            val (reservation, stage, reason) =
                jdbc
                    .query(
                        "SELECT reservation_id,stage,blocked_reason FROM change_case WHERE property_id=? AND change_id=?",
                        { row, _ -> Triple(row.getString(1), row.getString(2), row.getString(3)) },
                        propertyId,
                        changeId,
                    ).singleOrNull() ?: throw ApiFailure.missing()
            val proposals =
                jdbc.query(
                    "SELECT proposal_id,room_id,room_label,expected_reservation_version,status FROM room_proposal " +
                        "WHERE change_id=? ORDER BY proposed_at,proposal_id",
                    { row, _ -> ChangeProposal(row.getString(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5)) },
                    changeId,
                )
            GetRoomChangeResult(reservation, stage, reason, proposals, operations.find(propertyId, reservation, changeId))
        }
}
