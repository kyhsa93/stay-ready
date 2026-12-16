package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.AssignmentProblem
import stayready.readiness.application.command.AssignmentProblemStore
import stayready.readiness.application.command.CheckTicket
import java.sql.Timestamp
import java.time.Instant

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcAssignmentProblems(
    private val jdbc: JdbcTemplate,
) : AssignmentProblemStore {
    override fun existing(problem: AssignmentProblem) =
        jdbc
            .queryForList(
                "SELECT problem_id FROM readiness_problem WHERE property_id=? AND reservation_id=? AND target_key=? " +
                    "AND reason_code=? AND closed_at IS NULL FOR UPDATE",
                String::class.java,
                problem.property,
                problem.reservation,
                problem.target,
                problem.reason,
            ).singleOrNull()

    override fun open(
        problem: AssignmentProblem,
        id: String,
        at: Instant,
    ) {
        jdbc.update(
            "INSERT INTO readiness_problem(problem_id,property_id,reservation_id,target_key,reason_code,opened_at) VALUES(?,?,?,?,?,?)",
            id,
            problem.property,
            problem.reservation,
            problem.target,
            problem.reason,
            Timestamp.from(at),
        )
    }

    override fun resolve(
        ticket: CheckTicket,
        at: Instant,
    ) {
        jdbc.update(
            "UPDATE readiness_problem SET closed_at=? WHERE property_id=? AND reservation_id=? AND closed_at IS NULL " +
                "AND reason_code IN ('unassigned','partial-assignment','overlapping-assignment','out-of-service','fault')",
            Timestamp.from(at),
            ticket.property,
            ticket.reservation,
        )
    }

    override fun needsDelivery(
        id: String,
        version: Long,
    ) = jdbc.queryForObject(
        "SELECT NOT EXISTS(SELECT 1 FROM change_case WHERE problem_id=?) AND NOT EXISTS(" +
            "SELECT 1 FROM event_outbox o WHERE producer='readiness' AND event_type='AssignmentProblemIdentified' " +
            "AND envelope_json->>'$.data.problemId'=? AND envelope_json->>'$.sourceVersion'=? " +
            "AND NOT EXISTS(SELECT 1 FROM subscriber_receipt r WHERE r.subscriber='room-change' " +
            "AND r.producer=o.producer AND r.event_id=o.event_id))",
        Boolean::class.java,
        id,
        id,
        version.toString(),
    ) == true
}
