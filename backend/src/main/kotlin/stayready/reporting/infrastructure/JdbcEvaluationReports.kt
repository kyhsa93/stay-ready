package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.EvaluationCase
import stayready.reporting.application.query.EvaluationComparison
import stayready.reporting.application.query.EvaluationMetric
import stayready.reporting.application.query.EvaluationReadPort

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcEvaluationReports(
    private val jdbc: JdbcTemplate,
) : EvaluationReadPort {
    private val emptyMetrics =
        listOf(
            "on-time-readiness",
            "review-time-reduction",
            "automatic-resolution",
            "miss-rate",
            "false-alarm-rate",
        ).associateWith { EvaluationMetric(0.0, 0, null) }

    override fun properties(runId: String) =
        jdbc
            .queryForList(
                "SELECT property_id FROM evaluation_property WHERE run_id=?",
                String::class.java,
                runId,
            ).requireNoNulls()

    override fun sampleSize(runId: String) =
        jdbc
            .queryForList(
                "SELECT sample_size FROM evaluation_run WHERE run_id=?",
                Long::class.java,
                runId,
            ).singleOrNull()

    override fun comparisons(runId: String): List<EvaluationComparison> {
        val metrics = mutableMapOf<String, MutableMap<String, EvaluationMetric>>()
        jdbc.query(
            "SELECT comparison_id,metric,numerator,denominator,value FROM evaluation_metric WHERE run_id=?",
            RowCallbackHandler { rs ->
                val comparison = metrics.getOrPut(rs.getString("comparison_id")) { mutableMapOf() }
                val ratio = rs.getDouble("value").takeUnless { rs.wasNull() }
                comparison[rs.getString("metric")] = EvaluationMetric(rs.getDouble("numerator"), rs.getLong("denominator"), ratio)
            },
            runId,
        )
        return jdbc.query(
            "SELECT comparison_id,exception_fraction,review_seconds,method FROM evaluation_comparison " +
                "WHERE run_id=? ORDER BY comparison_id",
            { rs, _ ->
                EvaluationComparison(
                    rs.getDouble("exception_fraction"),
                    rs.getLong("review_seconds"),
                    rs.getString("method"),
                    emptyMetrics + metrics[rs.getString("comparison_id")].orEmpty(),
                )
            },
            runId,
        )
    }

    override fun cases(runId: String) =
        jdbc.query(
            "SELECT kind,reservation_id,problem_id,notice_id,occurred_at,expected_result,observed_result FROM evaluation_case " +
                "WHERE run_id=? ORDER BY occurred_at,comparison_id,case_id",
            { rs, _ ->
                EvaluationCase(
                    rs.getString("kind"),
                    rs.getString("reservation_id"),
                    rs.getString("problem_id"),
                    rs.getString("notice_id"),
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("expected_result"),
                    rs.getString("observed_result"),
                )
            },
            runId,
        )
}
