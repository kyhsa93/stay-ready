package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt

fun interface ActiveOperationLock {
    fun active(key: String): Attempt?
}
