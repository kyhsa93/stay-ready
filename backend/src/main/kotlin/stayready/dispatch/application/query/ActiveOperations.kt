package stayready.dispatch.application.query

import stayready.dispatch.application.Attempt

fun interface ActiveOperations {
    fun active(key: String): Attempt?
}
