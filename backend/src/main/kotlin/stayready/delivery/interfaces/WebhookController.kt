package stayready.delivery.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.http.ResponseEntity
import org.springframework.transaction.TransactionException
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import stayready.delivery.application.EventStore
import stayready.delivery.application.Receipt
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import java.time.Clock

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookController(
    private val store: EventStore,
    private val clock: Clock,
) {
    @PostMapping("/api/v1/webhooks/{producer}", consumes = ["application/json"])
    fun receive(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable producer: String,
        @RequestBody body: ByteArray,
    ): ResponseEntity<Map<String, String>> {
        val event = WebhookParser.parse(scope, producer, body)
        val result =
            try {
                store.receive(event, clock.instant())
            } catch (_: DataAccessException) {
                throw unavailable()
            } catch (_: TransactionException) {
                throw unavailable()
            }
        if (result == Receipt.CONFLICT) throw ApiFailure(409, "event-conflict", "동일한 이벤트 ID에 다른 내용이 저장되어 있습니다.")
        return ResponseEntity.accepted().body(mapOf("eventId" to event.eventId))
    }

    private fun unavailable() = ApiFailure(503, "inbox-unavailable", "이벤트를 저장할 수 없습니다.")
}
