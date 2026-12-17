package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.dispatch.application.Command
import stayready.dispatch.application.Outcome
import stayready.dispatch.application.event.OperationTransitionedEvent
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OperationLedgerTests {
    @Test
    fun serializesDuplicateHandoffsAndCancellation() {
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
                jdbc.execute(
                    "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                        "reservation_version BIGINT,assignment_version BIGINT,reservation_status VARCHAR(20),room_id VARCHAR(20)," +
                        "PRIMARY KEY(property_id,reservation_id))",
                )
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
                jdbc.update("INSERT INTO arrival VALUES ('p','A',5,12,8,'confirmed','1205')")
                val store = operationLedger(jdbc, tx, eventBusOf())
                val now = Instant.parse("2026-12-16T06:00:00Z")
                val command = Command("p", "A", "access-grant", 8, "1205", "{}", generation = 5)

                fun status(key: String) = jdbc.queryForObject("SELECT status FROM operation WHERE operation_key=?", String::class.java, key)

                fun <T> race(action: () -> T) = List(2) { CompletableFuture.supplyAsync { action() } }.map { it.get(10, TimeUnit.SECONDS) }
                val brokenProjection =
                    operationLedger(
                        jdbc,
                        tx,
                        eventBusOf(
                            object : EventHandler<OperationTransitionedEvent> {
                                override fun handle(event: OperationTransitionedEvent) {
                                    error("history unavailable")
                                }
                            },
                        ),
                    )
                assertFailsWith<IllegalStateException> { brokenProjection.schedule(command, now) }
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operation", Int::class.java))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operation_attempt", Int::class.java))
                val key = requireNotNull(race { store.schedule(command, now) }.distinct().single())
                assertEquals("scheduled", status(key))
                assertFailsWith<IllegalStateException> { brokenProjection.handoff(key, now) { true } }
                assertEquals("scheduled", status(key))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(handed_off_at) FROM operation_attempt", Int::class.java))
                val attempt = race { store.handoff(key, now) { true } }.filterNotNull().single()
                assertEquals("{}", attempt.command.json)
                assertEquals("in-flight", status(key))
                store.record(key, 0, Outcome("unknown"), now)
                assertEquals(false, store.retry(key, now))
                store.record(key, 0, Outcome("transient-failure"), now)
                assertEquals(listOf(false, true), race { store.retry(key, now.plusSeconds(10)) }.sorted())
                assertNull(store.handoff(key, now) { true })
                val old = requireNotNull(store.schedule(command.copy(kind = "guest-notice"), now))
                jdbc.update("UPDATE arrival SET check_generation=6")
                assertNull(store.handoff(key, now.plusSeconds(10)) { true })
                assertEquals("cancelled", status(key))
                val refresh = command.copy(generation = 6, json = """{"room":"other"}""")
                assertEquals(listOf(key, key), race { store.schedule(refresh, now.plusSeconds(11)) })
                assertEquals("scheduled", status(key))
                val due =
                    jdbc.queryForObject(
                        "SELECT scheduled_at FROM operation_attempt WHERE operation_key=? AND attempt_no=1",
                        java.sql.Timestamp::class.java,
                        key,
                    )
                assertEquals(now.plusSeconds(10), due?.toInstant())
                val retried = race { store.handoff(key, now.plusSeconds(11)) { true } }.filterNotNull().single()
                assertEquals(1L, retried.number)
                assertEquals(6L, retried.command.generation)
                assertEquals("{}", retried.command.json)
                assertEquals(true, store.record(key, 1, Outcome("succeeded"), now.plusSeconds(12)))
                assertNull(store.handoff(old, now) { true })
                val latest = command.copy(kind = "guest-notice", generation = 6)
                assertEquals("cancelled", status(old))
                assertEquals(old, store.schedule(latest.copy(generation = 5), now))
                assertEquals("cancelled", status(old))
                assertEquals(listOf(old, old), race { store.schedule(latest, now) })
                assertEquals("scheduled", status(old))
                assertEquals(
                    6L,
                    race { store.handoff(old, now) { true } }
                        .filterNotNull()
                        .single()
                        .command.generation,
                )
                assertEquals(true, store.record(old, 0, Outcome("succeeded"), now))
                jdbc.update("UPDATE arrival SET check_generation=7")
                assertEquals(old, store.schedule(latest.copy(generation = 7), now))
                assertEquals("succeeded", status(old))
                assertNull(store.handoff(old, now) { true })
                val revoke = command.copy(kind = "access-revocation", basis = 7, target = "grant", generation = null)
                val states = listOf("transient-failure", "in-flight", "unknown", "scheduled", "permanent-failure", "succeeded")
                states.forEachIndexed { index, phase ->
                    val generation = 7L + index
                    val original = revoke.copy(target = phase, generation = generation)
                    val operation = requireNotNull(store.schedule(original, now))
                    if (phase != "scheduled") {
                        requireNotNull(store.handoff(operation, now) { true })
                        if (phase != "in-flight") store.record(operation, 0, Outcome(phase, "{}", "first"), now)
                    }
                    jdbc.update("UPDATE arrival SET check_generation=?", generation + 1)
                    val replacement = original.copy(generation = generation + 1, json = """{"modified":true}""")
                    assertEquals(operation, store.schedule(replacement, now.plusSeconds(1)))
                    assertEquals(phase, status(operation))
                    if (phase == "scheduled") {
                        val first = requireNotNull(store.handoff(operation, now.plusSeconds(2)) { true })
                        assertEquals(generation + 1, first.command.generation)
                        store.record(operation, 0, Outcome("succeeded"), now.plusSeconds(3))
                        return@forEachIndexed
                    }
                    assertNull(store.handoff(operation, now.plusSeconds(2)) { true })
                    if (phase in setOf("succeeded", "permanent-failure")) {
                        assertEquals(false, store.retry(operation, now.plusSeconds(12)))
                        return@forEachIndexed
                    }
                    if (phase != "transient-failure") {
                        assertEquals(false, store.retry(operation, now.plusSeconds(1)))
                        assertEquals(true, store.record(operation, 0, Outcome("transient-failure", "{}", "first"), now.plusSeconds(2)))
                    }
                    assertEquals(true, store.retry(operation, now.plusSeconds(12)))
                    val next = requireNotNull(store.handoff(operation, now.plusSeconds(12)) { true })
                    assertEquals(1L, next.number)
                    assertEquals(generation + 1, next.command.generation)
                    assertEquals("{}", next.command.json)
                    assertEquals(
                        "first",
                        jdbc.queryForObject(
                            "SELECT reason_code FROM operation_attempt WHERE operation_key=? " +
                                "AND attempt_no=0 AND status='transient-failure'",
                            String::class.java,
                            operation,
                        ),
                    )
                }
                val before = requireNotNull(store.schedule(revoke, now))
                val after = requireNotNull(store.schedule(revoke.copy(target = "other"), now))
                assertEquals(after, store.handoff(after, now) { true }?.key)
                tx.write {
                    jdbc.update("UPDATE arrival SET reservation_status='cancelled'")
                    assertEquals(1, store.cancelScheduled("p", "A", now))
                }
                assertNull(store.handoff(before, now) { true })
                assertEquals(before, store.schedule(revoke.copy(generation = 7L + states.size), now))
                assertEquals("cancelled", status(before))
                assertEquals(false, store.record(after, 0, Outcome("succeeded", "{}"), now))
                assertEquals(false, store.record(after, 0, Outcome("unknown"), now))
                assertEquals("succeeded", status(after))
                assertNull(store.schedule(revoke.copy(target = "new"), now))
            }
        }
    }
}
