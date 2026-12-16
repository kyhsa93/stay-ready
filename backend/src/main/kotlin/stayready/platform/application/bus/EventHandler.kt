package stayready.platform.application.bus

interface EventHandler<E : Event> {
    fun handle(event: E)
}
