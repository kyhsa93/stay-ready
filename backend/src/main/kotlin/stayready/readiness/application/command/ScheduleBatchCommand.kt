package stayready.readiness.application.command

import stayready.platform.application.bus.Command
import java.time.LocalDate

data class ScheduleBatchCommand(
    val propertyId: String,
    val checkId: String,
    val localDate: LocalDate,
) : Command<Boolean>
