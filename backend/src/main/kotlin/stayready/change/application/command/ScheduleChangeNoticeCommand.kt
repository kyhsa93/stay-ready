package stayready.change.application.command

import stayready.shared.cqrs.application.Command

data class ScheduleChangeNoticeCommand(
    val plan: PreparedAccess,
) : Command<Boolean>
