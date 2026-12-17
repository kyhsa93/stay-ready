package stayready.shared.clock.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import stayready.shared.clock.application.VirtualClock
import stayready.shared.security.application.RuntimeSettings
import java.time.Clock
import java.time.Duration

@Configuration(proxyBeanMethods = false)
class ClockConfiguration {
    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"])
    fun virtualClock(env: Environment): Clock {
        val settings = RuntimeSettings.from(env)
        val initial = requireNotNull(settings.clock)
        val origin = settings.origin ?: return VirtualClock(initial)
        return Clock.offset(Clock.systemUTC(), Duration.between(origin, initial))
    }

    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"], havingValue = "false", matchIfMissing = true)
    fun systemClock(): Clock = Clock.systemUTC()
}
