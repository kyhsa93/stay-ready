package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent

fun interface CancellationEffect {
    fun handle(event: CheckCompletedEvent)
}
