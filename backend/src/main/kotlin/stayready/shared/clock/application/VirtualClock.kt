package stayready.shared.clock.application

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

class VirtualClock private constructor(
    private val time: AtomicReference<Instant>,
    private val zoneId: ZoneId,
) : Clock() {
    constructor(initial: Instant) : this(AtomicReference(initial), ZoneOffset.UTC)

    override fun instant(): Instant = time.get()

    override fun getZone(): ZoneId = zoneId

    override fun withZone(zone: ZoneId): VirtualClock = VirtualClock(time, zone)

    fun set(instant: Instant) = time.set(instant)

    fun advance(duration: Duration): Instant {
        require(!duration.isNegative)
        return time.updateAndGet { it.plus(duration) }
    }
}
