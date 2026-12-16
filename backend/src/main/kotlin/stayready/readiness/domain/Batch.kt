package stayready.readiness.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

sealed interface BatchDecision {
    data class Accepted(
        val batch: Batch,
    ) : BatchDecision

    data object Replay : BatchDecision

    data object Conflict : BatchDecision

    data object WrongDay : BatchDecision
}

class Batch private constructor(
    val propertyId: String,
    val checkId: String,
    val date: LocalDate,
    private val zone: ZoneId,
    status: String,
    updated: Instant,
) {
    var status = status
        private set
    var updated = updated
        private set
    val pending get() = status == "pending"

    companion object {
        fun schedule(
            propertyId: String,
            checkId: String,
            date: LocalDate,
            timeZone: String,
            now: Instant,
            previous: Batch?,
        ): BatchDecision {
            if (previous != null) {
                require(previous.propertyId == propertyId && previous.checkId == checkId)
                return if (previous.date == date) BatchDecision.Replay else BatchDecision.Conflict
            }
            val batch = Batch(propertyId, checkId, date, ZoneId.of(timeZone), "pending", now)
            return if (batch.includes(now)) BatchDecision.Accepted(batch) else BatchDecision.WrongDay
        }

        internal fun restore(
            propertyId: String,
            checkId: String,
            date: LocalDate,
            timeZone: String,
            status: String,
            updated: Instant,
        ) = Batch(propertyId, checkId, date, ZoneId.of(timeZone), status, updated)
    }

    internal fun includes(at: Instant) = at.atZone(zone).toLocalDate() == date

    fun finish(
        results: List<String?>?,
        at: Instant,
    ): Boolean {
        if (!pending) return false
        val succeeded = results != null && results.all { it == "completed" || it == "superseded" }
        status = if (succeeded) "succeeded" else "failed"
        updated = at
        return true
    }
}
