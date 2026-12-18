package stayready

import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.mysql.MySQLContainer
import stayready.reporting.infrastructure.JdbcNotificationListing
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NotificationTests {
    @Test
    fun u12DistinctProducersWithSameEventId() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val jdbc = JdbcTemplate(DriverManagerDataSource(mysql.jdbcUrl, mysql.username, mysql.password))
            eventTables(jdbc)
            val insert = "INSERT INTO event_inbox VALUES (?,'shared','p1',?,JSON_OBJECT('data',CAST(? AS JSON)),NOW(6))"
            jdbc.update(insert, "pms", "ReservationChanged", """{"reservationId":"R1","roomId":null}""")
            jdbc.update(insert, "access", "AccessGrantPrepared", """{"reservationId":"R2","roomId":"1209"}""")
            jdbc.update(insert, "messaging", "GuestNoticeDispatched", """{"reservationId":"R3","roomId":"1210"}""")
            jdbc.update(insert, "housekeeping", "RoomConditionChanged", """{"roomId":"1211","cleaned":false,"inspected":true}""")
            val feed = JdbcNotificationListing(jdbc)
            val items = feed.latest("p1").associateBy { it.producer }
            assertEquals(4, items.size)
            assertEquals("R1", items.getValue("pms").reservationId)
            assertNull(items.getValue("pms").roomId)
            assertNull(items.getValue("access").cleaned)
            assertEquals("1209", items.getValue("access").roomId)
            assertEquals("R3", items.getValue("messaging").reservationId)
            assertEquals(false, items.getValue("housekeeping").cleaned)
            assertEquals(true, items.getValue("housekeeping").inspected)
            assertEquals(emptyList(), feed.latest("p2"))
        }
    }
}
