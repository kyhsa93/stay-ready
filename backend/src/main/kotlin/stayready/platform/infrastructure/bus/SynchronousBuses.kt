package stayready.platform.infrastructure.bus

import org.springframework.aop.support.AopUtils
import org.springframework.core.ResolvableType
import org.springframework.core.annotation.AnnotationAwareOrderComparator
import stayready.platform.application.bus.Command
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.CommandHandler
import stayready.platform.application.bus.Event
import stayready.platform.application.bus.EventBus
import stayready.platform.application.bus.EventHandler
import stayready.platform.application.bus.Query
import stayready.platform.application.bus.QueryBus
import stayready.platform.application.bus.QueryHandler

private val messageRoles = listOf(Command::class.java, Query::class.java, Event::class.java)

private object DispatchStack {
    private val active = ThreadLocal.withInitial { mutableSetOf<Class<*>>() }

    fun <R> dispatch(
        type: Class<*>,
        action: () -> R,
    ): R {
        val stack = active.get()
        check(stack.add(type)) { "순환 메시지 호출 ${type.name}" }
        try {
            return action()
        } finally {
            stack.remove(type)
            if (stack.isEmpty()) active.remove()
        }
    }
}

private fun messageType(
    handler: Any,
    role: Class<*>,
    marker: Class<*>,
): Class<*> {
    val target = AopUtils.getTargetClass(handler)
    val type = ResolvableType.forClass(target).`as`(role)
    val message = requireNotNull(type.getGeneric(0).resolve()) { "메시지 타입 누락 ${target.name}" }
    require(messageRoles.singleOrNull { it.isAssignableFrom(message) } == marker) { "메시지 역할 불일치 ${message.name}" }
    require(
        !java.lang.reflect.Modifier
            .isAbstract(message.modifiers) && !type.hasUnresolvableGenerics(),
    ) {
        "지원하지 않는 처리기 ${target.name}"
    }
    if (marker != Event::class.java) {
        val expected = ResolvableType.forClass(message).`as`(marker).getGeneric(0)
        val actual = type.getGeneric(1)
        require(expected.isAssignableFrom(actual) && actual.isAssignableFrom(expected)) { "결과 타입 불일치 ${target.name}" }
    }
    return message
}

private fun <T : Any> indexed(
    handlers: List<T>,
    role: Class<*>,
    marker: Class<*>,
) = handlers.groupBy { messageType(it, role, marker) }.mapValues { (type, entries) ->
    require(entries.size == 1) { "처리기 중복 ${type.name}" }
    entries.single()
}

class SynchronousCommandBus(
    handlers: List<CommandHandler<*, *>>,
) : CommandBus {
    private val registered = indexed(handlers, CommandHandler::class.java, Command::class.java)

    @Suppress("UNCHECKED_CAST")
    override fun <R> execute(command: Command<R>): R =
        DispatchStack.dispatch(command.javaClass) {
            val handler = checkNotNull(registered[command.javaClass]) { "명령 처리기 미등록 ${command.javaClass.name}" }
            (handler as CommandHandler<Command<R>, R>).execute(command)
        }
}

class SynchronousQueryBus(
    handlers: List<QueryHandler<*, *>>,
) : QueryBus {
    private val registered = indexed(handlers, QueryHandler::class.java, Query::class.java)

    @Suppress("UNCHECKED_CAST")
    override fun <R> execute(query: Query<R>): R =
        DispatchStack.dispatch(query.javaClass) {
            val handler = checkNotNull(registered[query.javaClass]) { "조회 처리기 미등록 ${query.javaClass.name}" }
            (handler as QueryHandler<Query<R>, R>).execute(query)
        }
}

class SynchronousEventBus(
    handlers: List<EventHandler<*>>,
) : EventBus {
    private val registered =
        handlers
            .sortedWith(AnnotationAwareOrderComparator.INSTANCE.withSourceProvider { AopUtils.getTargetClass(it) })
            .groupBy { messageType(it, EventHandler::class.java, Event::class.java) }

    @Suppress("UNCHECKED_CAST")
    override fun publish(event: Event) =
        DispatchStack.dispatch(event.javaClass) {
            registered[event.javaClass].orEmpty().forEach { (it as EventHandler<Event>).handle(event) }
        }
}
