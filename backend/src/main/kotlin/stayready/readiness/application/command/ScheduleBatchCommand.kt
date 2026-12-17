package stayready.readiness.application.command

import stayready.shared.cqrs.application.Command
import java.time.LocalDate

data class ScheduleBatchCommand(
    val propertyId: String,
    val checkId: String,
    val localDate: LocalDate,
) : Command<Boolean>
