package stayready.shared.http.application

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.format.DateTimeParseException

data class ServiceResponse(
    val status: Int,
    val body: String,
    val notSentReason: String? = null,
)

interface ServiceClient {
    fun exchange(
        service: String,
        propertyId: String,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: String? = null,
    ): ServiceResponse?
}

fun JsonNode.fieldText(name: String): String = required(name).also { require(it.isString) }.asString().also { require(it.isNotBlank()) }

fun JsonNode.version(name: String): Long? {
    val value = required(name)
    if (value.isNull) return null
    require(value.isIntegralNumber && value.canConvertToLong())
    return value.asLong().also { require(it >= 0) }
}

fun <T> JsonNode.rows(
    name: String,
    decode: (JsonNode) -> T,
): List<T> = required(name).also { require(it.isArray) }.toList().map(decode)

fun <T> ServiceResponse.decode(
    mapper: JsonMapper,
    parse: (JsonNode) -> T,
): T? =
    try {
        if (status == 200) parse(mapper.readTree(body)) else null
    } catch (_: JacksonException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: DateTimeParseException) {
        null
    }

fun <T> ServiceClient.snapshot(
    mapper: JsonMapper,
    service: String,
    propertyId: String,
    path: List<String>,
    query: Map<String, String>,
    decodeItem: (JsonNode) -> T,
): Snapshot<T> =
    SnapshotReader.read { cursor ->
        if (CallDeadline.limit(Long.MAX_VALUE) == 0L || Thread.currentThread().isInterrupted) return@read null
        val params = if (cursor == null) query else query + ("cursor" to cursor)
        exchange(service, propertyId, path, params)?.decode(mapper) {
            SourcePage(
                it.fieldText("snapshotId"),
                it.version("sourceVersion"),
                Instant.parse(it.fieldText("observedAt")),
                it.rows("items", decodeItem),
                if (it.required("nextCursor").isNull) null else it.fieldText("nextCursor"),
            )
        }
    }
