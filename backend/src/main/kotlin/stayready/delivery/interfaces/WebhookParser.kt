package stayready.delivery.interfaces

import stayready.delivery.application.Envelope
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

object WebhookParser {
    private val mapper =
        JsonMapper
            .builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build()

    fun parse(
        scope: AccessScope,
        producer: String,
        body: ByteArray,
    ): Envelope =
        try {
            val root = mapper.readTree(body)
            require(root.isObject)
            if (scope.actor != producer || root.text("producer") != producer) throw ApiFailure.denied()
            val propertyId = root.text("propertyId")
            scope.requireProperty(propertyId)
            val eventId = root.text("eventId")
            require(eventId.codePointCount(0, eventId.length) <= 128)
            require(root.version("schemaVersion") == 1L)
            root.time("occurredAt")
            val data = root.required("data")
            require(data.isObject)
            if (data.has("propertyId")) require(data.text("propertyId") == propertyId)
            if (!root.required("sourceVersion").isNull) root.version("sourceVersion") else require(data.has("observedAt"))
            if (data.has("observedAt")) data.time("observedAt")
            if (data.has("operationKey")) data.text("operationKey")
            val type = root.text("eventType")
            require(root.text("sourceId") == data.source(producer, type))
            Envelope(producer, eventId, propertyId, type, mapper.writeValueAsString(root))
        } catch (_: JacksonException) {
            throw invalid()
        } catch (_: IllegalArgumentException) {
            throw invalid()
        } catch (_: DateTimeParseException) {
            throw invalid()
        }

    private fun JsonNode.source(
        producer: String,
        type: String,
    ): String =
        when (producer) {
            "pms" -> {
                version("reservationVersion")
                date("checkInDate")
                date("checkOutDate")
                when (type) {
                    "ReservationChanged", "ReservationCancelled" -> {
                        time("checkInAt")
                        require(text("status") == if (type == "ReservationChanged") "confirmed" else "cancelled")
                    }

                    "AssignmentChanged" -> {
                        version("assignmentVersion")
                        for (key in listOf("previousRoomId", "roomId")) if (!required(key).isNull) text(key)
                    }

                    else -> {
                        throw invalid()
                    }
                }
                text("reservationId")
            }

            "housekeeping" -> {
                require(type == "RoomConditionChanged")
                for (key in listOf("cleaned", "inspected", "outOfService")) require(required(key).isBoolean)
                text("roomId")
            }

            "access", "messaging" -> {
                text("roomId")
                text("reservationId")
                version("assignmentVersion")
                if (producer == "access") {
                    require(type == "AccessGrantPrepared" || type == "AccessGrantRevoked")
                    text("grantId")
                } else {
                    require(type == "GuestNoticeDispatched")
                    time("dispatchedAt")
                    text("operationKey")
                    text("noticeId")
                }
            }

            else -> {
                throw invalid()
            }
        }

    private fun JsonNode.text(name: String): String =
        required(name).also { require(it.isString) }.asString().also { require(it.isNotBlank()) }

    private fun JsonNode.version(name: String): Long {
        val value = required(name)
        require(value.isIntegralNumber && value.canConvertToLong())
        return value.asLong().also { require(it >= 0) }
    }

    private fun JsonNode.date(name: String) {
        val value = text(name)
        require(value.length == 10)
        LocalDate.parse(value)
    }

    private fun JsonNode.time(name: String) {
        val value = text(name)
        require(timestamp.matches(value))
        OffsetDateTime.parse(value)
    }

    private val timestamp = Regex("""\d{4}-\d{2}-\d{2}[Tt]\d{2}:\d{2}:\d{2}(\.\d+)?([Zz]|[+-]\d{2}:\d{2})""")

    private fun invalid() = ApiFailure(400, "invalid-event", "이벤트 형식이나 값이 올바르지 않습니다.")
}
