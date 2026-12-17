package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.query.GetRoomChangeQuery
import stayready.change.application.query.GetRoomChangeQueryHandler
import stayready.change.infrastructure.JdbcChangeDetails
import stayready.dispatch.application.query.ListChangeOperationsQueryHandler
import stayready.dispatch.infrastructure.JdbcChangeOperations
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChangeDetailTests {
    @Test
    fun isolatesProposalsAndOperationResultsByChange() {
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
                    "CREATE TABLE change_case(change_id VARCHAR(10),property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                        "stage VARCHAR(30),blocked_reason VARCHAR(30))",
                )
                jdbc.execute(
                    "CREATE TABLE room_proposal(change_id VARCHAR(10),proposal_id VARCHAR(10),room_id VARCHAR(10)," +
                        "room_label VARCHAR(12),expected_reservation_version BIGINT,status VARCHAR(20),proposed_at DATETIME)",
                )
                jdbc.execute(
                    "CREATE TABLE operation(operation_key VARCHAR(10),property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                        "change_id VARCHAR(10),kind VARCHAR(30),status VARCHAR(30),created_at DATETIME,updated_at DATETIME)",
                )
                jdbc
                    .update(
                        "INSERT INTO change_case VALUES ('c1','p1','A','blocked','assignment-superseded'),('c2','p1','A','review',NULL)",
                    )
                jdbc.update(
                    "INSERT INTO room_proposal VALUES ('c1','q1','1205','1205호',12,'superseded',NOW())," +
                        "('c2','q2','1206','1206호',13,'pending',NOW())",
                )
                jdbc.update(
                    "INSERT INTO operation VALUES ('a','p1','A','c1','assignment-change','succeeded',NOW(),'2026-12-16 06:00:00')," +
                        "('b','p1','A','c1','access-revocation','in-flight',NOW(),NOW())," +
                        "('c','p1','A','c2','guest-notice','scheduled',NOW(),NOW())",
                )
                val details =
                    queryBusOf(
                        GetRoomChangeQueryHandler(
                            JdbcChangeDetails(jdbc),
                            queryBusOf(ListChangeOperationsQueryHandler(JdbcChangeOperations(jdbc))),
                            tx,
                        ),
                    )
                assertEquals(
                    404,
                    assertFailsWith<ApiFailure> { details.execute(GetRoomChangeQuery(AccessScope("both", setOf("p1", "p2")), "p2", "c1")) }
                        .status,
                )
                val change = details.execute(GetRoomChangeQuery(AccessScope("both", setOf("p1", "p2")), "p1", "c1"))
                assertEquals("A", change.reservationId)
                assertEquals("blocked", change.stage)
                assertEquals("assignment-superseded", change.blockedReason)
                val proposal = change.proposals.single()
                assertEquals("q1", proposal.id)
                assertEquals("superseded", proposal.status)
                assertEquals("1205호", proposal.roomLabel)
                assertEquals(12L, proposal.expectedReservationVersion)
                assertEquals(listOf("assignment-change", "access-revocation"), change.operations.map { it.kind })
                assertEquals(listOf("succeeded", "in-flight"), change.operations.map { it.status })
                assertEquals(Instant.parse("2026-12-16T06:00:00Z"), change.operations.first().lastUpdatedAt)
            }
        }
    }
}
