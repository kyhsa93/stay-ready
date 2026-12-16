package stayready.platform.application.bus

interface EventBus {
    fun publish(event: Event)
}
