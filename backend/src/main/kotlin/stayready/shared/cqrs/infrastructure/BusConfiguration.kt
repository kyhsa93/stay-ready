package stayready.shared.cqrs.infrastructure

import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import stayready.shared.cqrs.application.Command
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.cqrs.application.Event
import stayready.shared.cqrs.application.EventBus
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.cqrs.application.Query
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.cqrs.application.QueryHandler

@Configuration(proxyBeanMethods = false)
class BusConfiguration {
    @Bean
    fun commandBus(handlers: ObjectProvider<CommandHandler<*, *>>): CommandBus =
        object : CommandBus, SmartInitializingSingleton {
            private val bus by lazy { SynchronousCommandBus(handlers.toList()) }

            override fun afterSingletonsInstantiated() {
                bus
            }

            override fun <R> execute(command: Command<R>): R = bus.execute(command)
        }

    @Bean
    fun queryBus(handlers: ObjectProvider<QueryHandler<*, *>>): QueryBus =
        object : QueryBus, SmartInitializingSingleton {
            private val bus by lazy { SynchronousQueryBus(handlers.toList()) }

            override fun afterSingletonsInstantiated() {
                bus
            }

            override fun <R> execute(query: Query<R>): R = bus.execute(query)
        }

    @Bean
    fun eventBus(handlers: ObjectProvider<EventHandler<*>>): EventBus =
        object : EventBus, SmartInitializingSingleton {
            private val bus by lazy { SynchronousEventBus(handlers.toList()) }

            override fun afterSingletonsInstantiated() {
                bus
            }

            override fun publish(event: Event) = bus.publish(event)
        }
}
