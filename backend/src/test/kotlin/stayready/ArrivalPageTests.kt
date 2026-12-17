package stayready

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import stayready.readiness.application.query.ArrivalPosition
import stayready.readiness.application.query.DailyArrivalReadPort
import stayready.readiness.application.query.GetReadinessSummaryQuery
import stayready.readiness.application.query.GetReadinessSummaryQueryHandler
import stayready.readiness.application.query.ListArrivalsQuery
import stayready.readiness.application.query.ListArrivalsQueryHandler
import stayready.readiness.application.query.StoredDailyArrival
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ArrivalPageTests {
    private val now = Instant.parse("2026-12-16T07:00:00.123456Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val tx =
        object : Transactions {
            override fun <T : Any> snapshot(block: () -> T) = block()

            override fun <T : Any> write(block: () -> T): T = error("read only")
        }
    private val rows =
        (1..600)
            .map {
                StoredDailyArrival("r:Z:$it", now, "1203", "ready", if (it % 2 == 0) "urgent" else "normal", false, null, emptyMap())
            }.toMutableList()
    private var read = 0
    private val port =
        object : DailyArrivalReadPort {
            override fun timeZone(propertyId: String) = "Asia/Seoul"

            override fun position(
                propertyId: String,
                date: LocalDate,
                id: String,
            ) = rows.find { it.id == id }?.let { ArrivalPosition(it.checkIn, it.id) }

            override fun scan(
                propertyId: String,
                date: LocalDate,
                after: ArrivalPosition?,
                chunkSize: Int,
            ) = rows.asSequence().drop(if (after == null) 0 else 1 + rows.indexOfFirst { it.id == after.id }).onEach { read++ }
        }
    private val list = ListArrivalsQueryHandler(port, tx, clock)
    private val query = ListArrivalsQuery(AccessScope("operator", setOf("p1")), "p1", "urgent", null, null, 1)

    @Test
    fun stopsAfterLookaheadAndUsesUnfilteredAnchor() {
        val cursor = requireNotNull(list.execute(query).nextCursor)
        assertEquals(4, read)
        rows[1] = rows[1].copy(priority = "normal")
        val next = query.copy(cursor = cursor)
        assertEquals(
            "r:Z:4",
            list
                .execute(next)
                .arrivals
                .single()
                .reservationId,
        )
        assertEquals(400, assertThrows<ApiFailure> { list.execute(next.copy(priority = null)) }.status)
        rows[1] = rows[1].copy(checkIn = now.plusSeconds(1))
        assertEquals(400, assertThrows<ApiFailure> { list.execute(next) }.status)
        assertEquals(400, assertThrows<ApiFailure> { list.execute(next.copy(cursor = "!")) }.status)
    }

    @Test
    fun summaryCountsAllAndEmptyPageHasNoCursor() {
        val summary = GetReadinessSummaryQueryHandler(port, tx, clock).execute(GetReadinessSummaryQuery(query.scope, "p1"))
        assertEquals(600, summary.total)
        assertEquals(300, summary.urgent)
        assertEquals(600, summary.ready)
        assertNull(list.execute(query.copy(readiness = "not-ready")).nextCursor)
    }
}
