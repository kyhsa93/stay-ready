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
import stayready.shared.transaction.application.Transactions

@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class MySqlConfiguration {
    @Bean
    fun dataSource(env: Environment): HikariDataSource {
        val host = env.getRequiredProperty("MYSQL_HOST")
        val port = env.getRequiredProperty("MYSQL_PORT").toInt()
        val database = env.getRequiredProperty("MYSQL_DATABASE")
        require(database.matches(Regex("[A-Za-z0-9_-]+")))
        return HikariDataSource().apply {
            jdbcUrl = "jdbc:mysql://$host:$port/$database?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
            username = env.getRequiredProperty("MYSQL_USER")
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
    fun transactions(
        jdbc: JdbcTemplate,
        manager: JpaTransactionManager,
    ): Transactions = JdbcTransactions(jdbc, manager)
}
