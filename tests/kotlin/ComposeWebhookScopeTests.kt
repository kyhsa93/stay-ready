package stayready

import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.util.ServletRequestPathUtils
import stayready.delivery.interfaces.WebhookParser
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import stayready.shared.security.interfaces.ApiAccess
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ComposeWebhookScopeTests {
    private val producers = listOf("pms", "housekeeping", "access", "messaging")

    private fun access(compose: Boolean): ApiAccess {
        val mapper = JsonMapper()
        val tokens = (producers + "operator").associateWith { "mock-$it" }
        val env = MockEnvironment().withProperty("E2E_TOKENS", mapper.writeValueAsString(tokens)).withProperty("SIM_PROPERTY_COUNT", "3")
        if (compose) env.setProperty("SIM_NETWORK", "compose")
        return ApiAccess(env, mapper)
    }

    private fun ApiAccess.scope(
        actor: String,
        path: String = "webhooks/$actor",
    ): AccessScope {
        val request = MockHttpServletRequest("POST", "/api/v1/$path")
        request.addHeader("Authorization", "Bearer mock-$actor")
        ServletRequestPathUtils.parseAndCache(request)
        preHandle(request, MockHttpServletResponse(), Any())
        return request.getAttribute("accessScope") as AccessScope
    }

    private fun parse(
        scope: AccessScope,
        property: String,
    ) {
        val body =
            """
            {"eventId":"e1","eventType":"ReservationChanged","schemaVersion":1,
            "producer":"pms","propertyId":"$property","sourceId":"R046","sourceVersion":13,
            "occurredAt":"2026-12-16T15:30:00+09:00","data":{"reservationId":"R046",
            "reservationVersion":13,"status":"confirmed","checkInAt":"2026-12-16T07:30:00Z",
            "checkInDate":"2026-12-16","checkOutDate":"2026-12-18"}}
            """.trimIndent()
        assertEquals("e1", WebhookParser.parse(scope, "pms", body.toByteArray()).eventId)
    }

    @Test
    fun composeProducersCoverSeededProperties() {
        val api = access(true)
        for (property in listOf("p1", "p2", "p3")) parse(api.scope("pms"), property)
        for (actor in producers) assertEquals(setOf("p1", "p2", "p3"), api.scope(actor).properties)
    }

    @Test
    fun preserveOtherRestrictions() {
        val api = access(true)
        assertEquals(403, assertFailsWith<ApiFailure> { parse(api.scope("pms"), "p4") }.status)
        assertEquals(403, assertFailsWith<ApiFailure> { api.scope("operator", "properties/p2/arrivals") }.status)
        assertEquals(403, assertFailsWith<ApiFailure> { api.scope("access", "webhooks/pms") }.status)
        val local = access(false)
        for (actor in producers) assertEquals(setOf("p1"), local.scope(actor).properties)
        assertEquals(403, assertFailsWith<ApiFailure> { parse(local.scope("pms"), "p2") }.status)
    }
}
