package stayready

import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.annotation.Order
import stayready.platform.application.bus.Command
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.CommandHandler
import stayready.platform.application.bus.Event
import stayready.platform.application.bus.EventBus
import stayready.platform.application.bus.EventHandler
import stayready.platform.application.bus.Query
import stayready.platform.application.bus.QueryBus
import stayready.platform.application.bus.QueryHandler
import stayready.platform.infrastructure.bus.BusConfiguration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class BusTests {
    private data object Start : Command<Unit>

    private data object Lookup : Query<String?>

    private data object Changed : Event

    private data object Unobserved : Event

    private data object Ambiguous : Command<Unit>, Query<Unit>

    private class Reader : QueryHandler<Lookup, String?> {
        override fun execute(query: Lookup): String? = null
    }

    private class Writer(
        private val events: EventBus,
    ) : CommandHandler<Start, Unit> {
        override fun execute(command: Start) = events.publish(Changed)
    }

    private class Observer(
        private val commands: CommandBus,
    ) : EventHandler<Changed> {
        var calls = 0

        override fun handle(event: Changed) {
            calls++
            if (calls == 1) commands.execute(Start)
        }
    }

    @Test
    fun registrationRejectsMissingAndDuplicateSingleHandlers() {
        assertFailsWith<IllegalStateException> { commandBusOf().execute(Start) }
        assertFailsWith<IllegalStateException> { queryBusOf().execute(Lookup) }
        assertFailsWith<IllegalArgumentException> { commandBusOf(Writer(eventBusOf()), Writer(eventBusOf())) }
        assertFailsWith<IllegalArgumentException> { queryBusOf(Reader(), Reader()) }
        eventBusOf().publish(Unobserved)
    }

    @Test
    fun ambiguousMessageCannotBeRegistered() {
        val handler =
            object : CommandHandler<Ambiguous, Unit> {
                override fun execute(command: Ambiguous) = Unit
            }
        assertFailsWith<IllegalArgumentException> { commandBusOf(handler) }
    }

    @Test
    fun proxiedHandlerResolvesConcreteMessageAndPreservesNull() {
        val proxy = ProxyFactory(Reader()).proxy as QueryHandler<*, *>
        assertNull(queryBusOf(proxy).execute(Lookup))
    }

    @Test
    fun springRegistersAllRolesAndClearsCyclesAfterFailure() {
        AnnotationConfigApplicationContext(BusConfiguration::class.java, Writer::class.java, Observer::class.java, Reader::class.java).use {
            val commands = it.getBean(CommandBus::class.java)
            val queries = it.getBean(QueryBus::class.java)
            val events = it.getBean(EventBus::class.java)
            assertFailsWith<IllegalStateException> { commands.execute(Start) }
            assertEquals(Unit, commands.execute(Start))
            assertEquals(2, it.getBean(Observer::class.java).calls)
            assertNull(queries.execute(Lookup))
            events.publish(Unobserved)
        }
    }

    @Order(1)
    private class First(
        private val calls: MutableList<String>,
    ) : EventHandler<Changed> {
        override fun handle(event: Changed) {
            calls.add("first")
        }
    }

    @Order(2)
    private class Second(
        private val calls: MutableList<String>,
        private val failure: RuntimeException,
    ) : EventHandler<Changed> {
        override fun handle(event: Changed) {
            calls.add("second")
            throw failure
        }
    }

    @Test
    fun eventHandlersRunInOrderAndStopOnOriginalFailure() {
        val calls = mutableListOf<String>()
        val failure = IllegalStateException("projection failed")
        val last =
            object : EventHandler<Changed> {
                override fun handle(event: Changed) {
                    calls.add("last")
                }
            }
        val proxy = ProxyFactory(First(calls)).proxy as EventHandler<*>
        val events = eventBusOf(last, Second(calls, failure), proxy)
        events.publish(Unobserved)
        assertSame(failure, assertFailsWith<IllegalStateException> { events.publish(Changed) })
        assertEquals(listOf("first", "second"), calls)
    }
}
