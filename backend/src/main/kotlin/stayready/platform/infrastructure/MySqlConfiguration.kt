package stayready.platform.infrastructure

import com.zaxxer.hikari.HikariDataSource
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.JdbcTransactionManager
import stayready.platform.application.Transactions

@Configuration(proxyBeanMethods = false)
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
    fun transactionManager(dataSource: HikariDataSource) = JdbcTransactionManager(dataSource)

    @Bean
    fun transactions(
        jdbc: JdbcTemplate,
        manager: JdbcTransactionManager,
    ): Transactions = JdbcTransactions(jdbc, manager)
}
