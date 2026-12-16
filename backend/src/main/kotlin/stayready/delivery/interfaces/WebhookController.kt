package stayready.delivery.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import stayready.delivery.application.command.ReceiveWebhookCommand
import stayready.delivery.application.command.ReceiveWebhookCommandHandler
import stayready.delivery.domain.Receipt
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import java.time.Clock

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookController(
    private val clock: Clock,
    private val receive: ReceiveWebhookCommandHandler,
) {
    @PostMapping("/api/v1/webhooks/{producer}", consumes = ["application/json"])
    fun receive(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable producer: String,
        @RequestBody body: ByteArray,
    ): ResponseEntity<Map<String, String>> {
        val event = WebhookParser.parse(scope, producer, body)
        if (receive.execute(ReceiveWebhookCommand(event, clock.instant())) == Receipt.CONFLICT) {
            throw ApiFailure(409, "event-conflict", "동일한 이벤트 ID에 다른 내용이 저장되어 있습니다.")
        }
        return ResponseEntity.accepted().body(mapOf("eventId" to event.eventId))
    }
}
