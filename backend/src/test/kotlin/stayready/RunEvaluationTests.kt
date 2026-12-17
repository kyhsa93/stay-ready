package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.reporting.application.command.RunEvaluationCommand
import stayready.reporting.application.command.RunEvaluationCommandHandler
import stayready.reporting.domain.EvaluationPolicy
import stayready.reporting.domain.EvaluationRun
import stayready.reporting.domain.Measure
import stayready.reporting.domain.ReadinessChange
import stayready.reporting.domain.ReferenceProblem
import stayready.reporting.domain.ReviewObservation
import stayready.reporting.domain.ReviewSample
import stayready.reporting.infrastructure.persistence.EvaluationRunRepositoryImpl
import stayready.shared.clock.application.VirtualClock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class RunEvaluationTests {
    private val arrival = Instant.parse("2026-12-16T07:00:00Z")
    private val occurrence = arrival.minusSeconds(1200)

    private fun sample(
        id: String,
        seconds: Long,
        minutes: Int,
        cancelled: Boolean = false,
    ) = ReviewSample(
        id,
        arrival,
        if (cancelled) arrival.minusSeconds(120) else null,
        listOf(ReadinessChange(arrival.plusSeconds(seconds), true)),
        25.toBigDecimal(),
        minutes.toBigDecimal(),
    )

    @Test
    fun runValidatesIdentityAndOwnsItsSamples() {
        val changes = mutableListOf(ReadinessChange(arrival, true))
        val samples = mutableListOf(sample("A", 0, 1).copy(readinessChanges = changes))

        fun create(id: String) = EvaluationRun.create(id, "p", "c", "full-review", arrival, samples, emptyList(), emptyList())
        assertFailsWith<IllegalArgumentException> { create(" ") }
        val run = create("r")
        samples.add(samples.single())
        assertFailsWith<IllegalArgumentException> { create("duplicate") }
        samples.clear()
        changes.clear()
        assertEquals(true, run.samples.single().readyAtArrival())
        assertEquals(Measure(1, 1), run.result.metrics["on-time-readiness"])
    }

    @Test
    fun tc19ArrivalBoundaryAndIncorrectNotice() {
        val rows = listOf(sample("A", -1, 20), sample("B", 0, 0), sample("C", 1, 0), sample("D", -900, 0, true))
        val result =
            EvaluationPolicy.evaluate(
                rows,
                listOf(ReferenceProblem("B", "missing", occurrence)),
                listOf(ReviewObservation("A", null, "notice", occurrence, "notice1", "1205", "1203")),
                "exception-review",
            )
        assertEquals(Measure(2, 3), result.metrics["on-time-readiness"])
        assertEquals(Measure(80, 100), result.metrics["review-time-reduction"])
        val wrong = result.cases.single { it.kind == "wrong-room-notice" }
        assertEquals("notice1", wrong.noticeId)
        assertEquals("1205", wrong.expected)
        assertEquals("1203", wrong.observed)
        assertEquals("missing", result.cases.single { it.kind == "miss" }.problemId)
    }

    @Test
    fun tc19ApprovalAndEarlyAlertsCannotCountAsAutomaticRecoveryOrDetection() {
        val rows = listOf(sample("A", 0, 1), sample("B", 0, 1))
        val problems = rows.map { ReferenceProblem(it.reservationId, "access", occurrence) }
        val result =
            EvaluationPolicy.evaluate(
                rows,
                problems,
                listOf(
                    ReviewObservation("A", "access", "alert", occurrence.minusSeconds(1)),
                    ReviewObservation("B", "access", "operator-approval", occurrence),
                    ReviewObservation("B", "access", "automatic-resolution", arrival),
                ),
                "full-review",
            )
        assertEquals(Measure(0, 2), result.metrics["automatic-resolution"])
        assertEquals(Measure(1, 2), result.metrics["miss-rate"])
        assertEquals("A", result.cases.single().reservationId)
        assertEquals(Measure(0, 50), result.metrics["review-time-reduction"])
    }

    @Test
    fun tc19TwoReviewMethodsAcrossFourOperatingConditions() {
        for (count in listOf(5, 10)) {
            for (minutes in listOf(1, 2)) {
                val rows =
                    List(100) { index ->
                        sample("r$index", 0, if (index < count) minutes else 0).copy(fullReviewMinutes = "0.5".toBigDecimal())
                    }
                val problems = rows.take(count).map { ReferenceProblem(it.reservationId, "delay", occurrence) }
                val observations = problems.map { ReviewObservation(it.reservationId, it.problemId, "alert", occurrence) }
                val full = EvaluationPolicy.evaluate(rows, problems, observations, "full-review")
                val exceptions = EvaluationPolicy.evaluate(rows, problems, observations, "exception-review")
                assertEquals(3000L, full.reviewSeconds)
                assertEquals(60L * count * minutes, exceptions.reviewSeconds)
                assertEquals(count / 100.0, exceptions.exceptionFraction)
                assertEquals(
                    50 - count * minutes,
                    exceptions.metrics
                        .getValue("review-time-reduction")
                        .numerator
                        .intValueExact(),
                )
                assertEquals(
                    50,
                    exceptions.metrics
                        .getValue("review-time-reduction")
                        .denominator
                        .intValueExact(),
                )
                assertEquals(emptyList(), exceptions.cases)
            }
        }
    }

    @Test
    fun tc35Tc45PersistMetricsCasesAndRollback() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            AnnotationConfigApplicationContext().use { context ->
                context.environment =
                    MockEnvironment()
                        .withProperty("MYSQL_HOST", mysql.host)
                        .withProperty("MYSQL_PORT", mysql.firstMappedPort.toString())
                        .withProperty("MYSQL_DATABASE", mysql.databaseName)
                        .withProperty("MYSQL_USER", mysql.username)
                        .withProperty("MYSQL_PWD", mysql.password)
                context.register(MySqlConfiguration::class.java)
                context.refresh()
                val jdbc = context.getBean(JdbcTemplate::class.java)
                val tx = context.getBean(Transactions::class.java)
                val handler = commandBusOf(RunEvaluationCommandHandler(EvaluationRunRepositoryImpl(jdbc), tx, VirtualClock(arrival)))
                tables(jdbc)
                exercise(jdbc, handler)
            }
        }
    }

    private fun tables(jdbc: JdbcTemplate) {
        jdbc.execute("CREATE TABLE evaluation_run(run_id VARCHAR(10) PRIMARY KEY,started_at DATETIME(6),sample_size BIGINT)")
        jdbc.execute("CREATE TABLE evaluation_property(run_id VARCHAR(10),property_id VARCHAR(10))")
        jdbc.execute(
            "CREATE TABLE evaluation_sample(run_id VARCHAR(10),property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "check_in_at DATETIME(6),cancelled BIGINT)",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_problem(run_id VARCHAR(10),property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "problem_id VARCHAR(12),expected_result TEXT,PRIMARY KEY(run_id,reservation_id,problem_id))",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_comparison(run_id VARCHAR(10),comparison_id VARCHAR(8),exception_fraction DOUBLE," +
                "review_seconds BIGINT,method VARCHAR(32))",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_metric(run_id VARCHAR(10),comparison_id VARCHAR(8),metric VARCHAR(32),numerator DOUBLE," +
                "denominator DOUBLE,value DOUBLE GENERATED ALWAYS AS (numerator/NULLIF(denominator,0)) VIRTUAL)",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_case(run_id VARCHAR(10),comparison_id VARCHAR(8),case_id VARCHAR(8),property_id VARCHAR(10)," +
                "reservation_id VARCHAR(8),problem_id VARCHAR(12),notice_id VARCHAR(8),kind VARCHAR(32),occurred_at DATETIME(6)," +
                "expected_result TEXT,observed_result TEXT,CHECK(run_id<>'reject'))",
        )
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        handler: CommandBus,
    ) {
        val first = sample("A", -600, 30)
        val rows =
            listOf(
                first.copy(readinessChanges = listOf(ReadinessChange(arrival.minusSeconds(1), false)) + first.readinessChanges),
                sample("B", -1, 20),
                sample("C", 0, 0),
                sample("D", -900, 10, true),
            )
        val problems =
            listOf("access", "cleaning", "access").map { ReferenceProblem("A", it, occurrence) } +
                ReferenceProblem("D", "cancelled", occurrence)
        val signals =
            listOf(
                ReviewObservation("A", "access", "alert", occurrence),
                ReviewObservation("A", "access", "automatic-resolution", occurrence.plusSeconds(60)),
                ReviewObservation("B", null, "alert", occurrence.plusSeconds(20)),
                ReviewObservation("B", null, "alert", occurrence.plusSeconds(10)),
            )
        val input = RunEvaluationCommand("run", "p1", "cmp", rows, problems, signals)
        assertFailsWith<org.springframework.dao.DataAccessException> { handler.execute(input.copy(runId = "reject")) }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM evaluation_metric", Int::class.java))
        assertEquals("run", handler.execute(input))
        assertEquals(3, jdbc.queryForObject("SELECT sample_size FROM evaluation_run", Int::class.java))
        assertEquals(3600, jdbc.queryForObject("SELECT review_seconds FROM evaluation_comparison", Int::class.java))
        val metrics =
            jdbc
                .query(
                    "SELECT metric,numerator,denominator FROM evaluation_metric",
                    { rs, _ -> rs.getString(1) to Measure(rs.getInt(2), rs.getInt(3)) },
                ).toMap()
        assertEquals(
            mapOf(
                "on-time-readiness" to Measure(2, 3),
                "review-time-reduction" to Measure(40, 100),
                "automatic-resolution" to Measure(1, 2),
                "miss-rate" to Measure(1, 2),
                "false-alarm-rate" to Measure(1, 2),
            ),
            metrics,
        )
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM evaluation_case", Int::class.java))
        assertEquals("cleaning", jdbc.queryForObject("SELECT problem_id FROM evaluation_case WHERE kind='miss'", String::class.java))
        assertEquals("B", jdbc.queryForObject("SELECT reservation_id FROM evaluation_case WHERE kind='false-alarm'", String::class.java))
        assertNull(jdbc.queryForObject("SELECT problem_id FROM evaluation_case WHERE kind='false-alarm'", String::class.java))
        handler.execute(input.copy(runId = "empty", samples = emptyList(), problems = emptyList(), observations = emptyList()))
        assertEquals(
            5,
            jdbc
                .queryForObject("SELECT COUNT(*) FROM evaluation_metric WHERE run_id='empty' AND value IS NULL", Int::class.java),
        )
    }
}
