package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.command.AssignmentProblemStore

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcAssignmentProblems(
    private val jdbc: JdbcTemplate,
) : AssignmentProblemStore {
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
