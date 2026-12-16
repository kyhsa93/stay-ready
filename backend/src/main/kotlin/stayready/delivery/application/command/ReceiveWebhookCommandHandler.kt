package stayready.delivery.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionException
import stayready.delivery.application.EventStore
import stayready.delivery.application.Receipt
import stayready.platform.application.ApiFailure
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReceiveWebhookCommandHandler(
    private val store: EventStore,
    private val clock: Clock,
) {
    fun execute(command: ReceiveWebhookCommand) {
        val event = command.event
        val result =
            try {
                store.receive(event, clock.instant())
            } catch (_: DataAccessException) {
                throw unavailable()
            } catch (_: TransactionException) {
                throw unavailable()
            }
        if (result == Receipt.CONFLICT) throw ApiFailure(409, "event-conflict", "동일한 이벤트 ID에 다른 내용이 저장되어 있습니다.")
    }

    private fun unavailable() = ApiFailure(503, "inbox-unavailable", "이벤트를 저장할 수 없습니다.")
}
