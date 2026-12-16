package stayready.platform.infrastructure.bus

import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import stayready.platform.application.bus.Command
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.CommandHandler
import stayready.platform.application.bus.Event
import stayready.platform.application.bus.EventBus
import stayready.platform.application.bus.EventHandler
import stayready.platform.application.bus.Query
import stayready.platform.application.bus.QueryBus
import stayready.platform.application.bus.QueryHandler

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
