package stayready.shared.cqrs.application

interface EventBus {
    fun publish(event: Event)
}
