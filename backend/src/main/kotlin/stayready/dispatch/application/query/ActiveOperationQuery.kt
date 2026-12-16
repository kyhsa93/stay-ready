package stayready.dispatch.application.query

import stayready.dispatch.application.Attempt

fun interface ActiveOperationQuery {
    fun active(key: String): Attempt?
}
