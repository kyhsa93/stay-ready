package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.change.application.command.ApplyFinalCheckCommand
import stayready.change.application.command.FinalCheckState

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcFinalCheckState(
    private val jdbc: JdbcTemplate,
) : FinalCheckState {
    override fun current(command: ApplyFinalCheckCommand) =
        jdbc
            .queryForList(
                "SELECT 1 FROM arrival a JOIN readiness_check c USING(property_id,reservation_id) " +
                    "WHERE a.property_id=? AND a.reservation_id=? AND a.reservation_status<>'cancelled' " +
                    "AND c.check_id=? AND c.generation=? AND a.check_generation=c.generation " +
                    "AND c.assignment_version=? AND a.assignment_version=c.assignment_version AND c.notice_id=? " +
                    "AND c.status='completed' AND c.verdict=? AND a.readiness=c.verdict " +
                    "AND (c.verdict='not-ready' OR (c.verdict='ready' AND 5=(SELECT COUNT(DISTINCT condition_kind) " +
                    "FROM condition_observation o WHERE o.check_id=c.check_id AND o.status='met' " +
                    "AND o.condition_kind IN ('reservation','assignment','housekeeping','access','notice')))) FOR UPDATE",
                Int::class.java,
                command.property,
                command.reservation,
                command.checkId,
                command.generation,
                command.assignment,
                command.noticeId,
                command.verdict,
            ).isNotEmpty()
}
