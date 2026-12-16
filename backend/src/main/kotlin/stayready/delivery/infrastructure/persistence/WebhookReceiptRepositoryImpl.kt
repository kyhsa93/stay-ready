package stayready.delivery.infrastructure.persistence

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.delivery.domain.StoredWebhook
import stayready.delivery.domain.WebhookReceipt
import stayready.delivery.domain.WebhookReceiptRepository
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class WebhookReceiptRepositoryImpl(
    private val jdbc: JdbcTemplate,
) : WebhookReceiptRepository {
    override fun saveWebhookReceipt(receipt: WebhookReceipt): Boolean =
        try {
            jdbc.update(
                "INSERT INTO event_inbox (producer,event_id,property_id,event_type,envelope_json,received_at) VALUES (?,?,?,?,?,?)",
                receipt.producer,
                receipt.eventId,
                receipt.propertyId,
                receipt.eventType,
                receipt.json,
                Timestamp.from(receipt.receivedAt),
            )
            true
        } catch (_: DuplicateKeyException) {
            false
        }

    override fun compareWebhook(
        producer: String,
        eventId: String,
        json: String,
    ): StoredWebhook =
        jdbc
            .query(
                "SELECT property_id,event_type,envelope_json=CAST(? AS JSON) FROM event_inbox WHERE producer=? AND event_id=? FOR SHARE",
                { rs, _ -> StoredWebhook(rs.getString(1), rs.getString(2), rs.getBoolean(3)) },
                json,
                producer,
                eventId,
            ).single()
}
