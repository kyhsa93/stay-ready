package stayready.shared.cqrs.application

interface CommandHandler<C : Command<R>, R> {
    fun execute(command: C): R
}
