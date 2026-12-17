package stayready

import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.cqrs.application.QueryHandler
import stayready.shared.cqrs.infrastructure.SynchronousCommandBus
import stayready.shared.cqrs.infrastructure.SynchronousEventBus
import stayready.shared.cqrs.infrastructure.SynchronousQueryBus

internal fun commandBusOf(vararg handlers: CommandHandler<*, *>) = SynchronousCommandBus(handlers.toList())

internal fun eventBusOf(vararg handlers: EventHandler<*>) = SynchronousEventBus(handlers.toList())

internal fun queryBusOf(vararg handlers: QueryHandler<*, *>) = SynchronousQueryBus(handlers.toList())
