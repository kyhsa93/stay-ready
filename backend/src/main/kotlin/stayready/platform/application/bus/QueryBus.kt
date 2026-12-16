package stayready.platform.application.bus

interface QueryBus {
    fun <R> execute(query: Query<R>): R
}
