package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.GrantRevocationState

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcGrantRevocationState(
    private val jdbc: JdbcTemplate,
) : GrantRevocationState {
    override fun revoking(
        ticket: CheckTicket,
        grant: String,
    ) = jdbc
        .queryForList(
            "SELECT 1 FROM operation WHERE property_id=? AND reservation_id=? AND kind='access-revocation' " +
                "AND basis_version=? AND target_ref=? AND status<>'permanent-failure'",
            Int::class.java,
            ticket.property,
            ticket.reservation,
            ticket.assignmentVersion,
            grant,
        ).isNotEmpty()
}
