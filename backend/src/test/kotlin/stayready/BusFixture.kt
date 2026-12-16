package stayready

import stayready.platform.application.bus.CommandHandler
import stayready.platform.application.bus.EventHandler
import stayready.platform.application.bus.QueryHandler
import stayready.platform.infrastructure.bus.SynchronousCommandBus
import stayready.platform.infrastructure.bus.SynchronousEventBus
import stayready.platform.infrastructure.bus.SynchronousQueryBus

internal fun commandBusOf(vararg handlers: CommandHandler<*, *>) = SynchronousCommandBus(handlers.toList())

internal fun eventBusOf(vararg handlers: EventHandler<*>) = SynchronousEventBus(handlers.toList())

internal fun queryBusOf(vararg handlers: QueryHandler<*, *>) = SynchronousQueryBus(handlers.toList())
