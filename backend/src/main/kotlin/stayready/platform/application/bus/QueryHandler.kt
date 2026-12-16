package stayready.platform.application.bus

interface QueryHandler<Q : Query<R>, R> {
    fun execute(query: Q): R
}
