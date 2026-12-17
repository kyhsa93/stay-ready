package stayready

import org.junit.jupiter.api.Test
import stayready.delivery.interfaces.WebhookParser
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WebhookParserTests {
    private val scope = AccessScope("housekeeping", setOf("p1"))
    private val timestamp = "2026-12-16T15:30:00+09:00"
    private val body =
        """
        {"eventId":"e1","eventType":"RoomConditionChanged","schemaVersion":1,
        "producer":"housekeeping","propertyId":"p1","sourceId":"101","sourceVersion":null,
        "occurredAt":"$timestamp","data":{"roomId":"101","cleaned":true,"inspected":false,
        "outOfService":true,"observedAt":"$timestamp"}}
        """.trimIndent()

    private fun parse(value: String) = WebhookParser.parse(scope, scope.actor, value.toByteArray())

    @Test
    fun unversionedObservationRequiresValidTimeAndTypedFields() {
        assertEquals("e1", parse(body).eventId)
        val invalid =
            listOf(
                body.replace("observedAt", "missing"),
                body.replace("+09:00", ""),
                body.replace("2026-12-16", "2026-02-30"),
                body.replace("null", "-1"),
                body.replace("null", "1.5"),
                body.replace("true", "1"),
                body.replace("RoomConditionChanged", "ReservationChanged"),
                body.replace("\"101\",\"cleaned\"", "\"102\",\"cleaned\""),
                body.replace("\"cleaned\":true", "\"cleaned\":false,\"cleaned\":true"),
                body + "{}",
            )
        invalid.forEach { assertEquals(400, assertFailsWith<ApiFailure> { parse(it) }.status) }
    }

    @Test
    fun bodyMustMatchAuthenticatedProducerAndProperty() {
        for (value in listOf(body.replace("housekeeping", "pms"), body.replace("p1", "p2"))) {
            assertEquals(403, assertFailsWith<ApiFailure> { parse(value) }.status)
        }
    }
}
