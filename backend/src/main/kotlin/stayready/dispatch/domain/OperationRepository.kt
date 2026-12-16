package stayready.dispatch.domain

interface OperationRepository {
    fun lockBasis(
        property: String,
        reservation: String,
    ): OperationBasis?

    fun findOperationByKey(key: String): Operation?

    fun findOperationKey(
        property: String,
        reservation: String,
        kind: String,
        basis: Long,
        target: String,
    ): String?

    fun samePayload(
        key: String,
        json: String,
    ): Boolean

    fun findScheduledOperations(
        property: String,
        reservation: String,
    ): List<Operation>

    fun candidates(): List<String>

    fun saveOperation(operation: Operation)
}
