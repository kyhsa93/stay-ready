package stayready.reporting.domain

object EvaluationPolicy {
    fun evaluate(
        samples: List<ReviewSample>,
        problems: List<ReferenceProblem>,
        observations: List<ReviewObservation>,
        method: String,
    ): Evaluation {
        require(method in setOf("exception-review", "full-review"))
        val ids = samples.map { it.reservationId }.toSet()
        require(ids.size == samples.size)
        require(problems.all { it.reservationId in ids && it.problemId.isNotBlank() })
        require(observations.all { it.reservationId in ids })
        val unique = problems.groupBy { it.reservationId to it.problemId }.map { (_, rows) -> rows.minBy { it.occurredAt } }
        val active = samples.filter { it.cancelledAt == null }.associateBy { it.reservationId }
        val actual = unique.filter { it.reservationId in active }
        val affected = actual.map { it.reservationId }.toSet()
        val normal = active.keys - affected
        val signals = observations.filter { it.reservationId in active }
        val indexed = signals.groupBy { it.reservationId to it.problemId }
        val cases = mutableListOf<Discrepancy>()
        var automatic = 0
        for (problem in actual) {
            val actions =
                indexed[problem.reservationId to problem.problemId]
                    .orEmpty()
                    .filter { it.at >= problem.occurredAt }
                    .map { it.kind }
                    .toSet()
            val assisted = "operator-approval" in actions || "manual-resolution" in actions
            val resolved = "automatic-resolution" in actions
            if (resolved && !assisted) automatic++
            if (!resolved && !assisted && "alert" !in actions) {
                cases
                    .add(
                        Discrepancy(problem.reservationId, problem.problemId, "miss", problem.occurredAt, problem.expectedResult, "missed"),
                    )
            }
        }
        val misses = cases.size
        val falseAlarms =
            signals
                .filter { it.kind == "alert" && it.reservationId in normal }
                .groupBy { it.reservationId }
        for ((reservation, alerts) in falseAlarms) {
            cases.add(Discrepancy(reservation, null, "false-alarm", alerts.minOf { it.at }, "normal", "alert"))
        }
        signals
            .filter { it.kind == "notice" || it.kind == "wrong-room-notice" }
            .distinctBy { it.reservationId to it.noticeId }
            .forEach {
                val expected = requireNotNull(it.expected)
                val observed = requireNotNull(it.observed)
                if (expected != observed) {
                    cases.add(
                        Discrepancy(
                            it.reservationId,
                            null,
                            "wrong-room-notice",
                            it.at,
                            expected,
                            observed,
                            requireNotNull(
                                it.noticeId,
                            ),
                        ),
                    )
                }
            }
        val full = samples.sumOf { it.fullReviewMinutes }
        val exceptions = samples.sumOf { it.exceptionReviewMinutes }
        val minutes = if (method == "full-review") full else exceptions
        val scale = if (full.stripTrailingZeros().scale() > 0) 60.toBigDecimal() else 1.toBigDecimal()
        val metrics =
            mapOf(
                "on-time-readiness" to Measure(active.values.count { it.readyAtArrival() }, active.size),
                "review-time-reduction" to Measure((full - minutes) * scale, full * scale),
                "automatic-resolution" to Measure(automatic, actual.size),
                "miss-rate" to Measure(misses, actual.size),
                "false-alarm-rate" to Measure(falseAlarms.size, normal.size),
            )
        return Evaluation(
            active.size,
            if (active.isEmpty()) 0.0 else affected.size.toDouble() / active.size,
            (minutes * 60.toBigDecimal()).longValueExact(),
            unique,
            metrics,
            cases,
        )
    }
}
