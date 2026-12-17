package stayready.shared.cqrs.application

interface CommandBus {
    fun <R> execute(command: Command<R>): R
}
