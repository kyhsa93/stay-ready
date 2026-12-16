package stayready.readiness.domain

interface BatchArrivalRepository {
    fun saveBatchArrival(arrival: BatchArrival)
}
