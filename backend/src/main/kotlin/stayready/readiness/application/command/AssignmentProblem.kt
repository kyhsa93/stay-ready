package stayready.readiness.application.command

data class AssignmentProblem(
    val property: String,
    val reservation: String,
    val room: String?,
    val reason: String,
) {
    val target: String get() = room ?: reservation
}
