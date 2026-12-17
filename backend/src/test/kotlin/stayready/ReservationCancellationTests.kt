package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.application.command.ReceiveWebhookCommand
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.Outcome
import stayready.readiness.application.command.CancelReservationCommand
import stayready.readiness.application.command.ExecuteCheckResult
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.transaction.application.Transactions
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun proposalTable(jdbc: JdbcTemplate) {
    jdbc.execute(
        "CREATE TABLE room_proposal(proposal_id VARCHAR(128) PRIMARY KEY,change_id VARCHAR(128)," +
            "room_id VARCHAR(128),room_label VARCHAR(128),expected_reservation_version BIGINT,check_in_date DATE," +
            "check_out_date DATE,proposed_at DATETIME(6),status VARCHAR(30),invalidation_reason VARCHAR(128))",
    )
}

internal fun historyTable(jdbc: JdbcTemplate) {
    jdbc.execute(
        "CREATE TABLE reservation_history(history_id BIGINT AUTO_INCREMENT PRIMARY KEY," +
            "property_id VARCHAR(10),reservation_id VARCHAR(10),operation_key VARCHAR(128)," +
            "change_id VARCHAR(10),occurred_at DATETIME(6),kind VARCHAR(30),result VARCHAR(30),reason VARCHAR(64))",
    )
}

internal fun operationTables(jdbc: JdbcTemplate) {
    jdbc.execute(
        "CREATE TABLE operation(operation_key VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
            "change_id VARCHAR(10),kind VARCHAR(30),basis_version BIGINT,target_ref VARCHAR(128)," +
            "request_json JSON,status VARCHAR(30),created_at DATETIME(6),updated_at DATETIME(6),result_json JSON," +
            "UNIQUE(property_id,reservation_id,kind,basis_version,target_ref))",
    )
    jdbc.execute(
        "CREATE TABLE operation_attempt(operation_key VARCHAR(128),attempt_no BIGINT,status VARCHAR(30)," +
            "scheduled_at DATETIME(6),handed_off_at DATETIME(6),finished_at DATETIME(6),reason_code VARCHAR(128)," +
            "PRIMARY KEY(operation_key,attempt_no))",
    )
}

class ReservationCancellationTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")

    private fun tables(jdbc: JdbcTemplate) {
        jdbc.execute(java.io.File("../contracts/events/inbox-retry.sql").readText())
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                "reservation_version BIGINT,assignment_version BIGINT,reservation_status VARCHAR(20),room_id VARCHAR(20)," +
                "PRIMARY KEY(property_id,reservation_id))",
        )
        operationTables(jdbc)
        jdbc.update("INSERT INTO arrival VALUES ('p','A',5,12,8,'confirmed','1205')")
        jdbc.update("INSERT INTO arrival VALUES ('other','A',5,12,8,'confirmed','1205')")
        jdbc.execute("ALTER TABLE arrival ADD row_version BIGINT DEFAULT 0,ADD readiness VARCHAR(30),ADD priority VARCHAR(30)")
        jdbc.execute("ALTER TABLE arrival ADD last_checked_at DATETIME(6)")
        jdbc.execute(
            "CREATE TABLE readiness_check(check_id VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "generation BIGINT,trigger_kind VARCHAR(20),request_key VARCHAR(128),assignment_version BIGINT," +
                "notice_id VARCHAR(128),requested_at DATETIME(6),finished_at DATETIME(6),status VARCHAR(20),verdict VARCHAR(20)," +
                "error_code VARCHAR(128),superseded_by VARCHAR(128),UNIQUE(property_id,reservation_id,generation))",
        )
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(30))")
        jdbc.update("INSERT INTO property VALUES('p','Asia/Seoul')")
        jdbc.execute(
            "CREATE TABLE readiness_problem(property_id VARCHAR(10),reservation_id VARCHAR(10),closed_at DATETIME(6)," +
                "problem_id VARCHAR(128),target_key VARCHAR(128),reason_code VARCHAR(64),opened_at DATETIME(6))",
        )
        jdbc.update("INSERT INTO readiness_problem VALUES ('p','A',NULL,'id','1205','fault',NOW())")
        jdbc.execute(
            "CREATE TABLE change_case(change_id VARCHAR(10),property_id VARCHAR(10),reservation_id VARCHAR(10),stage VARCHAR(30)," +
                "blocked_reason VARCHAR(30),row_version BIGINT,updated_at DATETIME(6))",
        )
        jdbc.update("INSERT INTO change_case VALUES ('c','p','A','blocked','hold',1,NULL),('old','p','A','completed',NULL,1,NULL)")
        jdbc.execute(
            "ALTER TABLE change_case ADD problem_id VARCHAR(128), ADD original_room_id VARCHAR(128)," +
                "ADD confirmed_assignment_version BIGINT, ADD notice_id VARCHAR(128), ADD last_applied_generation BIGINT DEFAULT 0," +
                "ADD created_at DATETIME(6)",
        )
        jdbc.update("UPDATE change_case SET problem_id=change_id,created_at=UTC_TIMESTAMP(),updated_at=UTC_TIMESTAMP()")
        proposalTable(jdbc)
        for (status in listOf("pending", "approved")) {
            jdbc.update(
                "INSERT INTO room_proposal VALUES (?,'c',?,'room',12,'2026-12-16','2026-12-18',UTC_TIMESTAMP(),?,NULL)",
                status,
                status,
                status,
            )
        }
        historyTable(jdbc)
        jdbc.execute(
            "CREATE TABLE event_inbox(producer VARCHAR(30),event_id VARCHAR(128),property_id VARCHAR(10),event_type VARCHAR(60)," +
                "envelope_json JSON,received_at DATETIME(6),PRIMARY KEY(producer,event_id))",
        )
        jdbc.execute(
            "CREATE TABLE subscriber_receipt(subscriber VARCHAR(30),producer VARCHAR(30),event_id VARCHAR(128),processed_at DATETIME(6)," +
                "PRIMARY KEY(subscriber,producer,event_id))",
        )
    }

    @Test
    fun tc23And29CancelOnlyWorkNotYetHandedOff() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    "--E2E_CLOCK=$now",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    tables(jdbc)
                    history(app, jdbc)
                    exercise(app, jdbc)
                }
        }
    }

    private fun history(
        app: ApplicationContext,
        jdbc: JdbcTemplate,
    ) {
        val history = app.getBean(HistoryProjection::class.java)
        val approval = HistoryRow("p", "A", now, "approval", "approved", changeId = "c")
        val writes = List(2) { CompletableFuture.supplyAsync { history.record(approval) } }
        assertEquals(1, writes.count { it.get(5, TimeUnit.SECONDS) })
        val store =
            ReadinessFixture(
                app.getBean(ReadinessCaseRepository::class.java),
                app.getBean(stayready.shared.transaction.application.Transactions::class.java),
            )
        val ticket = (store.start(StartCheckCommand("p", "A", "event"), now) as StartCheckResult.Started).ticket
        val verdict = ExecuteCheckResult.Verdict("not-ready", "urgent", "inspection-incomplete")
        assertFailsWith<IllegalStateException> { store.finish(ticket, now, verdict) { error("rollback") } }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM reservation_history", Int::class.java))
        assertTrue(store.finish(ticket, now, verdict) {})
        assertFalse(store.finish(ticket, now, verdict) {})
        assertEquals(
            "inspection-incomplete",
            jdbc.queryForObject(
                "SELECT reason FROM reservation_history WHERE kind='recheck' AND result='not-ready' AND occurred_at=?",
                String::class.java,
                java.sql.Timestamp.from(now),
            ),
        )
        val second = (store.start(StartCheckCommand("p", "A", "event"), now) as StartCheckResult.Started).ticket
        assertTrue(store.finish(second, now, verdict) {})
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM reservation_history WHERE kind='recheck'", Int::class.java))
    }

    private fun exercise(
        app: ApplicationContext,
        jdbc: JdbcTemplate,
    ) {
        val ledger = app.getBean(OperationLedger::class.java)
        val cancel = app.getBean(CommandBus::class.java)
        val tx = app.getBean(Transactions::class.java)
        val events = app.getBean(CommandBus::class.java)
        val dispatch = app.getBean(WebhookDeliveryWorker::class.java)
        val command = Command("p", "A", "access-grant", 8, "1205", "{}", "c")

        fun status(key: String) = jdbc.queryForObject("SELECT status FROM operation WHERE operation_key=?", String::class.java, key)
        val retry = requireNotNull(ledger.schedule(command, now))
        requireNotNull(ledger.handoff(retry, now) { true })
        assertTrue(ledger.record(retry, 0, Outcome("transient-failure"), now))
        assertTrue(ledger.retry(retry, now.plusSeconds(10)))
        val sent = requireNotNull(ledger.schedule(command.copy(kind = "access-revocation", target = "g"), now))
        requireNotNull(ledger.handoff(sent, now) { true })
        val scheduled = requireNotNull(ledger.schedule(command.copy(kind = "guest-notice"), now))
        val other = requireNotNull(ledger.schedule(command.copy(property = "other", changeId = null), now))

        fun rows() = jdbc.queryForList("SELECT * FROM reservation_history ORDER BY history_id")

        fun stage() = jdbc.queryForObject("SELECT stage FROM change_case WHERE change_id='c'", String::class.java)

        fun proposals() = jdbc.queryForList("SELECT status FROM room_proposal ORDER BY status", String::class.java)
        val before = rows()
        assertFalse(cancel.execute(CancelReservationCommand("p", "A", 11)))
        assertFailsWith<IllegalStateException> {
            tx.write<Unit> {
                assertTrue(cancel.execute(CancelReservationCommand("p", "A", 13)))
                assertEquals("cancelled", status(scheduled))
                assertEquals("cancelled", stage())
                assertEquals(1, rows().count { it["kind"] == "room-change" && it["result"] == "cancelled" && it["change_id"] == "c" })
                assertEquals(listOf("approved", "invalidated"), proposals())
                assertEquals(
                    setOf(retry, scheduled),
                    rows().filter { it["reason"] == "reservation-cancelled" }.map { it["operation_key"] }.toSet(),
                )
                error("rollback")
            }
        }
        assertEquals("scheduled", status(scheduled))
        assertEquals("scheduled", status(retry))
        assertEquals(before, rows())
        assertEquals("blocked", stage())
        assertEquals(listOf("approved", "pending"), proposals())
        val envelope =
            Envelope(
                "pms",
                "cancel",
                "p",
                "ReservationCancelled",
                """{"sourceId":"A","sourceVersion":13,"data":{"reservationId":"A","reservationVersion":13,"status":"cancelled"}}""",
            )
        events.execute(ReceiveWebhookCommand(envelope, now))
        val gate = CountDownLatch(1)
        val late =
            CompletableFuture.supplyAsync {
                assertTrue(gate.await(5, TimeUnit.SECONDS))
                ledger.handoff(scheduled, now.plusSeconds(11)) { error("cancelled") }
            }
        app.getBean(ArrivalLock::class.java).withArrivalLock("p", "A") {
            gate.countDown()
            assertTrue(dispatch.readinessNext())
        }
        assertNull(late.get(5, TimeUnit.SECONDS))
        assertTrue(dispatch.changeNext())
        assertFalse(cancel.execute(CancelReservationCommand("p", "A", 13)))
        assertEquals("cancelled", status(scheduled))
        assertEquals("cancelled", status(retry))
        assertNull(ledger.handoff(retry, now.plusSeconds(120)) { true })
        assertFalse(ledger.retry(retry, now.plusSeconds(120)))
        assertEquals("scheduled", status(other))
        assertEquals("in-flight", status(sent))
        assertFalse(ledger.record(sent, 0, Outcome("succeeded", """{"grantId":"g"}"""), now.plusSeconds(120)))
        assertEquals("succeeded", status(sent))
        assertNull(ledger.schedule(command.copy(kind = "assignment-change", basis = 13, target = "q"), now.plusSeconds(121)))
        assertEquals(
            setOf(scheduled, retry),
            jdbc
                .queryForList(
                    "SELECT operation_key FROM reservation_history WHERE reason='reservation-cancelled'",
                    String::class.java,
                ).requireNoNulls()
                .toSet(),
        )
        assertEquals(2, rows().count { it["reason"] == "reservation-cancelled" })
        assertEquals(1, rows().count { it["operation_key"] == sent && it["result"] == "succeeded" })
        assertEquals(1, rows().count { it["kind"] == "reservation" && it["result"] == "cancelled" })
        assertEquals(
            listOf("scheduled", "in-flight", "transient-failure", "blocked", "scheduled", "cancelled"),
            rows().filter { it["operation_key"] == retry }.map { it["result"] },
        )
        assertEquals("guest-notice", rows().single { it["result"] == "blocked" }["kind"])
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM operation_attempt WHERE operation_key=? AND attempt_no=1 AND handed_off_at IS NULL AND status='cancelled'",
                Int::class.java,
                retry,
            ),
        )
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM arrival WHERE reservation_status='cancelled' AND readiness='excluded' AND reservation_version=13",
                Int::class.java,
            ),
        )
        assertEquals(
            listOf("cancelled", "completed"),
            jdbc.queryForList("SELECT stage FROM change_case ORDER BY change_id", String::class.java),
        )
        assertEquals(
            listOf("approved", "invalidated"),
            jdbc.queryForList("SELECT status FROM room_proposal ORDER BY status", String::class.java),
        )
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM readiness_problem WHERE closed_at IS NULL", Int::class.java))
    }
}
