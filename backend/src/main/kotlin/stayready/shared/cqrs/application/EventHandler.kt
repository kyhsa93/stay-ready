package stayready.shared.cqrs.application

interface EventHandler<E : Event> {
    fun handle(event: E)
}
