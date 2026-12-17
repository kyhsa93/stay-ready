package stayready.shared.cqrs.application

interface QueryBus {
    fun <R> execute(query: Query<R>): R
}
