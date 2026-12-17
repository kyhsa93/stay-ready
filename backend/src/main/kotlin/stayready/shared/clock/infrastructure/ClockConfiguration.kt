package stayready.shared.clock.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import stayready.shared.clock.application.VirtualClock
import stayready.shared.security.application.RuntimeSettings
import java.time.Clock
import java.time.OffsetDateTime

@Configuration(proxyBeanMethods = false)
class ClockConfiguration {
    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"])
    fun virtualClock(env: Environment) = VirtualClock(requireNotNull(RuntimeSettings.from(env).clock))

    @Bean
    @ConditionalOnProperty(name = ["E2E_CLOCK"], havingValue = "false", matchIfMissing = true)
    fun systemClock(): Clock = Clock.systemUTC()
}
