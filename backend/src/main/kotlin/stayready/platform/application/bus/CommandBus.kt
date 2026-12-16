package stayready.platform.application.bus

interface CommandBus {
    fun <R> execute(command: Command<R>): R
}
