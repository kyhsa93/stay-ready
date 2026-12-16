package stayready.change.application.command

import stayready.platform.application.bus.Command

data class ScheduleChangeNoticeCommand(
    val plan: PreparedAccess,
) : Command<Boolean>
