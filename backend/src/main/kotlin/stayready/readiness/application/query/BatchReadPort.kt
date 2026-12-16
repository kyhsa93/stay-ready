package stayready.readiness.application.query

interface BatchReadPort {
    fun find(
        propertyId: String,
        checkId: String,
    ): GetBatchResult?
}
