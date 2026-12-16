package stayready.reporting.domain

import java.math.BigDecimal
import java.time.Instant

data class ReadinessChange(
    val at: Instant,
    val ready: Boolean,
)

data class ReviewSample(
    val reservationId: String,
    val checkInAt: Instant,
    val cancelledAt: Instant?,
    val readinessChanges: List<ReadinessChange>,
    val fullReviewMinutes: BigDecimal,
    val exceptionReviewMinutes: BigDecimal,
) {
    init {
        require(reservationId.isNotBlank() && fullReviewMinutes.signum() >= 0 && exceptionReviewMinutes.signum() >= 0)
    }

    fun readyAtArrival() = readinessChanges.filter { it.at <= checkInAt }.maxByOrNull { it.at }?.ready == true
}

data class ReferenceProblem(
    val reservationId: String,
    val problemId: String,
    val occurredAt: Instant,
    val expectedResult: String = "detected",
)

data class ReviewObservation(
    val reservationId: String,
    val problemId: String?,
    val kind: String,
    val at: Instant,
    val noticeId: String? = null,
    val expected: String? = null,
    val observed: String? = null,
)

data class Discrepancy(
    val reservationId: String,
    val problemId: String?,
    val kind: String,
    val at: Instant,
    val expected: String,
    val observed: String,
    val noticeId: String? = null,
)

data class Measure(
    val numerator: BigDecimal,
    val denominator: BigDecimal,
) {
    constructor(numerator: Int, denominator: Int) : this(numerator.toBigDecimal(), denominator.toBigDecimal())
}

data class Evaluation(
    val sampleSize: Int,
    val exceptionFraction: Double,
    val reviewSeconds: Long,
    val problems: List<ReferenceProblem>,
    val metrics: Map<String, Measure>,
    val cases: List<Discrepancy>,
)
