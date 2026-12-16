package stayready.readiness.application.command

import java.time.LocalDate

data class ScheduleBatchCommand(
    val propertyId: String,
    val checkId: String,
    val localDate: LocalDate,
)
