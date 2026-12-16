package stayready.readiness.domain

interface ReadinessCaseRepository {
    fun lockCase(
        property: String,
        reservation: String,
    ): ReadinessCase?

    fun lockCaseWithProblems(
        property: String,
        reservation: String,
    ): ReadinessCase?

    fun findManualCheck(
        property: String,
        reservation: String,
        key: String,
    ): String?

    fun findScheduledCheck(
        property: String,
        reservation: String,
        id: String,
    ): String?

    fun findWindow(
        property: String,
        reservation: String,
    ): CheckWindow?

    fun lockStatus(
        property: String,
        reservation: String,
        id: String,
        generation: Long,
    ): String?

    fun findCheckByGeneration(
        property: String,
        reservation: String,
        generation: Long,
    ): String?

    fun saveReadinessCase(case: ReadinessCase)
}
