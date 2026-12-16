package stayready.reporting.infrastructure.persistence

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.domain.EvaluationRun
import stayready.reporting.domain.EvaluationRunRepository
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class EvaluationRunRepositoryImpl(
    private val jdbc: JdbcTemplate,
) : EvaluationRunRepository {
    override fun saveEvaluationRun(run: EvaluationRun) {
        val site = run.propertyId
        val comparison = run.comparisonId
        val evaluation = run.result
        jdbc
            .update(
                "INSERT INTO evaluation_run(run_id,started_at,sample_size) VALUES(?,?,?)",
                run.id,
                Timestamp.from(run.startedAt),
                evaluation.sampleSize,
            )
        jdbc.update("INSERT INTO evaluation_property(run_id,property_id) VALUES(?,?)", run.id, site)
        for (sample in run.samples) {
            jdbc.update(
                "INSERT INTO evaluation_sample(run_id,property_id,reservation_id,check_in_at,cancelled) VALUES(?,?,?,?,?)",
                run.id,
                site,
                sample.reservationId,
                Timestamp.from(sample.checkInAt),
                sample.cancelledAt != null,
            )
        }
        for (problem in evaluation.problems) {
            jdbc.update(
                "INSERT INTO evaluation_problem(run_id,property_id,reservation_id,problem_id,expected_result) VALUES(?,?,?,?,?)",
                run.id,
                site,
                problem.reservationId,
                problem.problemId,
                problem.expectedResult,
            )
        }
        jdbc.update(
            "INSERT INTO evaluation_comparison(run_id,comparison_id,exception_fraction,review_seconds,method) VALUES(?,?,?,?,?)",
            run.id,
            comparison,
            evaluation.exceptionFraction,
            evaluation.reviewSeconds,
            run.method,
        )
        for ((metric, result) in evaluation.metrics) {
            jdbc.update(
                "INSERT INTO evaluation_metric(run_id,comparison_id,metric,numerator,denominator) VALUES(?,?,?,?,?)",
                run.id,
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
                run.id,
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
