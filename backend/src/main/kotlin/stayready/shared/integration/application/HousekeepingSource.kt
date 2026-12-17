package stayready.shared.integration.application

import java.time.Instant

data class HousekeepingRecord(
    val propertyId: String,
    val roomId: String,
    val cleaned: Boolean,
    val inspected: Boolean,
    val outOfService: Boolean,
    val assigneeId: String?,
    val observedAt: Instant,
    val sourceVersion: Long?,
)

fun interface HousekeepingSource {
    fun condition(
        propertyId: String,
        roomId: String,
    ): HousekeepingRecord?
}
