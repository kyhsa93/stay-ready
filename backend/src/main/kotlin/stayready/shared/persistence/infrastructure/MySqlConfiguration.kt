package stayready.shared.persistence.infrastructure

import com.zaxxer.hikari.HikariDataSource
import jakarta.persistence.EntityManagerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.transaction.annotation.EnableTransactionManagement
import stayready.shared.security.application.RuntimeSettings
import stayready.shared.transaction.application.Transactions

@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class MySqlConfiguration {
    @Bean
    fun dataSource(env: Environment): HikariDataSource {
        val settings = RuntimeSettings.from(env)
        return HikariDataSource().apply {
            maximumPoolSize = settings.maximum
            minimumIdle = settings.minimum
            connectionTimeout = settings.connectionTimeout.toLong()
            maxLifetime = settings.lifetime.toLong()
            jdbcUrl =
                "jdbc:mysql://${settings.host}:${settings.port}/${settings.database}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
            username = settings.user
            password = env.getRequiredProperty("MYSQL_PWD")
        }
    }

    @Bean
    fun jdbcTemplate(dataSource: HikariDataSource) = JdbcTemplate(dataSource)

    @Bean
    fun entityManagerFactory(dataSource: HikariDataSource) =
        LocalContainerEntityManagerFactoryBean().apply {
            setDataSource(dataSource)
            setPackagesToScan("stayready")
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(
                mapOf(
                    "hibernate.hbm2ddl.auto" to "none",
                    "jakarta.persistence.schema-generation.database.action" to "none",
                    "hibernate.jdbc.time_zone" to "UTC",
                    "hibernate.connection.handling_mode" to "DELAYED_ACQUISITION_AND_HOLD",
                ),
            )
        }

    @Bean
    fun transactionManager(factory: EntityManagerFactory) = JpaTransactionManager(factory)

    @Bean
    fun transactions(manager: JpaTransactionManager): Transactions = JdbcTransactions(manager)
}
