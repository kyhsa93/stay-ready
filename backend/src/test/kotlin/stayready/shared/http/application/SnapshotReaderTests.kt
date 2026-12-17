package stayready.shared.http.application

import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals

class SnapshotReaderTests {
    private val time = Instant.parse("2026-12-16T06:01:00Z")

    private fun page(
        id: String,
        cursor: String?,
        vararg items: String,
    ) = SourcePage(id, null, time, items.toList(), cursor)

    @Test
    fun onlySuccessfulEmptyScanConfirmsAbsence() {
        assertEquals(Snapshot.Complete<String>("s", null, time, emptyList()), SnapshotReader.read { page("s", null) })
        var attempts = 0
        val result =
            SnapshotReader.read<String> {
                attempts++
                null
            }
        assertEquals(Snapshot.Unknown, result)
        assertEquals(2, attempts)
    }

    @Test
    fun discardsFailedContinuationAndRestartsFromFirstPage() {
        for (invalid in listOf(null, page("other", null, "invalid"), page("old", "x"), page("old", ""))) {
            val calls = mutableListOf<String?>()
            val pages = listOf(page("old", "x", "stale"), invalid, page("new", "x", "a"), page("new", null, "b"))
            val result =
                SnapshotReader.read { cursor ->
                    calls.add(cursor)
                    pages[calls.lastIndex]
                }
            assertEquals(listOf(null, "x", null, "x"), calls)
            assertEquals(Snapshot.Complete("new", null, time, listOf("a", "b")), result)
        }
    }

    @Test
    fun secondFailureNeverExposesPartialItems() {
        val calls = mutableListOf<String?>()
        val result =
            SnapshotReader.read { cursor ->
                calls.add(cursor)
                when (cursor) {
                    null -> page("s", "x", "first")
                    "x" -> page("s", "y")
                    else -> page("s", "x")
                }
            }
        assertEquals(Snapshot.Unknown, result)
        assertEquals(listOf(null, "x", "y", null, "x", "y"), calls)
    }
}
