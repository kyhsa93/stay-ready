package stayready.change.application.command

fun interface FinalCheckState {
    fun current(command: ApplyFinalCheckCommand): Boolean
}
