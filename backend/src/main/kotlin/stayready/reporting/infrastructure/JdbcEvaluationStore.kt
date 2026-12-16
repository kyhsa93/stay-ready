package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.command.EvaluationStore
import stayready.reporting.application.command.RunEvaluationCommand
import stayready.reporting.domain.Evaluation
import java.sql.Timestamp
import java.time.Instant

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcEvaluationStore(
    private val jdbc: JdbcTemplate,
) : EvaluationStore {
    override fun save(
        command: RunEvaluationCommand,
        evaluation: Evaluation,
        at: Instant,
    ) {
        val (run, site, comparison) = command
        jdbc
            .update(
                "INSERT INTO evaluation_run(run_id,started_at,sample_size) VALUES(?,?,?)",
                run,
                Timestamp.from(at),
                evaluation.sampleSize,
            )
        jdbc.update("INSERT INTO evaluation_property(run_id,property_id) VALUES(?,?)", run, site)
        for (sample in command.samples) {
            jdbc.update(
                "INSERT INTO evaluation_sample(run_id,property_id,reservation_id,check_in_at,cancelled) VALUES(?,?,?,?,?)",
                run,
                site,
                sample.reservationId,
                Timestamp.from(sample.checkInAt),
                sample.cancelledAt != null,
            )
        }
        for (problem in evaluation.problems) {
            jdbc.update(
                "INSERT INTO evaluation_problem(run_id,property_id,reservation_id,problem_id,expected_result) VALUES(?,?,?,?,?)",
                run,
                site,
                problem.reservationId,
                problem.problemId,
                problem.expectedResult,
            )
        }
        jdbc.update(
            "INSERT INTO evaluation_comparison(run_id,comparison_id,exception_fraction,review_seconds,method) VALUES(?,?,?,?,?)",
            run,
            comparison,
            evaluation.exceptionFraction,
            evaluation.reviewSeconds,
            command.method,
        )
        for ((metric, result) in evaluation.metrics) {
            jdbc.update(
                "INSERT INTO evaluation_metric(run_id,comparison_id,metric,numerator,denominator) VALUES(?,?,?,?,?)",
                run,
                comparison,
                metric,
                result.numerator,
                result.denominator,
            )
        }
        evaluation.cases.forEachIndexed { index, entry ->
            jdbc.update(
                "INSERT INTO evaluation_case(run_id,comparison_id,case_id,property_id,reservation_id,problem_id,notice_id," +
                    "kind,occurred_at,expected_result,observed_result) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                run,
                comparison,
                index.toString(),
                site,
                entry.reservationId,
                entry.problemId,
                entry.noticeId,
                entry.kind,
                Timestamp.from(entry.at),
                entry.expected,
                entry.observed,
            )
        }
    }
}
