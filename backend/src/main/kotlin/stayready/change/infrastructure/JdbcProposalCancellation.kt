package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.ProposalCancellation

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcProposalCancellation(
    private val jdbc: JdbcTemplate,
) : ProposalCancellation {
    override fun invalidatePending(changeId: String) {
        jdbc.update(
            "UPDATE room_proposal SET status='invalidated',invalidation_reason='reservation-cancelled' WHERE change_id=? AND status='pending'",
            changeId,
        )
    }
}
