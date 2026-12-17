package stayready.shared.cqrs.application

interface QueryHandler<Q : Query<R>, R> {
    fun execute(query: Q): R
}
