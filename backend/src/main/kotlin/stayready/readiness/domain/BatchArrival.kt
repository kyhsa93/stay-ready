package stayready.readiness.domain

import java.time.Instant
import java.time.LocalDate

class BatchArrival private constructor(
    val propertyId: String,
    val reservationId: String,
    val version: Long,
    val grade: String,
    val checkInAt: Instant,
    val checkInDate: LocalDate,
    val checkOutDate: LocalDate,
    val status: String,
) {
    val readiness = "not-ready"
    val priority = "normal"

    companion object {
        fun register(
            batch: Batch,
            reservationId: String,
            version: Long,
            grade: String,
            checkInAt: Instant,
            checkOutDate: LocalDate,
            status: String,
            now: Instant,
        ): BatchArrival? {
            if (!batch.pending || status != "confirmed" || !batch.includes(checkInAt)) return null
            check(batch.includes(now))
            return BatchArrival(batch.propertyId, reservationId, version, grade, checkInAt, batch.date, checkOutDate, status)
        }
    }
}
