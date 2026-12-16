package stayready.platform.application.bus

interface CommandHandler<C : Command<R>, R> {
    fun execute(command: C): R
}
