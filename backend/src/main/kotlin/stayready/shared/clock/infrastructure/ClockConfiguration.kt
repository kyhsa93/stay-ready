package stayready.shared.clock.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import stayready.shared.clock.application.VirtualClock
import java.time.Clock
import java.time.OffsetDateTime

@Configuration(proxyBeanMethods = false)
class ClockConfiguration {
    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"])
    fun virtualClock(env: Environment) = VirtualClock(OffsetDateTime.parse(env.getRequiredProperty("E2E_CLOCK")).toInstant())

    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"], havingValue = "false", matchIfMissing = true)
    fun systemClock(): Clock = Clock.systemUTC()
}
