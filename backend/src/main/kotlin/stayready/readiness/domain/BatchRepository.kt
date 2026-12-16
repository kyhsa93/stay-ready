package stayready.readiness.domain

interface BatchRepository {
    fun lockTimeZone(propertyId: String): String?

    fun findBatch(
        propertyId: String,
        checkId: String,
    ): Batch?

    fun lockBatch(
        propertyId: String,
        checkId: String,
    ): Batch?

    fun saveBatch(batch: Batch)
}
