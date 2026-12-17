package stayready

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.readiness.application.command.CheckQueue
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.command.ExecuteCheckCommandHandler
import java.time.Clock

class CheckPollingTests {
    private inline fun <reified T> mock(): T = Mockito.mock(T::class.java)

    @Test
    fun busyHeadEndsSweepWhenQueueRepeats() {
        val queue = mock<CheckQueue>()
        val handler =
            ExecuteCheckCommandHandler(
                mock(),
                queue,
                mock(),
                mock(),
                mock(),
                Clock.systemUTC(),
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
            )
        Mockito.`when`(queue.pending()).thenReturn("busy")
        Mockito.`when`(queue.load("busy")).thenAnswer {
            assertFalse(handler.execute(ExecuteCheckCommand()))
            null
        }
        assertFalse(handler.execute(ExecuteCheckCommand("busy")))
        Mockito.verify(queue, Mockito.times(2)).pending()
        Mockito.verify(queue).load("busy")
    }
}
