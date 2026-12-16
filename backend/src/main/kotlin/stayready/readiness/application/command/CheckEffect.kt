package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent

fun interface CheckEffect {
    fun handle(event: CheckCompletedEvent)
}
