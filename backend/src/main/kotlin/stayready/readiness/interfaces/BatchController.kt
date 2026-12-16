package stayready.readiness.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import stayready.readiness.application.command.ScheduleBatchCommand
import stayready.readiness.application.command.ScheduleBatchCommandHandler
import stayready.readiness.application.query.GetBatchQuery
import stayready.readiness.application.query.GetBatchQueryHandler
import stayready.readiness.application.query.GetBatchResult
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.format.DateTimeParseException

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class BatchController(
    private val schedules: ScheduleBatchCommandHandler,
    private val records: GetBatchQueryHandler,
) {
    @GetMapping("/api/v1/properties/{propertyId}/readiness-checks/{checkId}")
    fun batch(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable checkId: String,
    ) = records.execute(GetBatchQuery(scope, propertyId, checkId))

    @PutMapping("/api/v1/properties/{propertyId}/readiness-checks/{checkId}")
    fun schedule(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable checkId: String,
        @RequestBody body: JsonNode,
    ): ResponseEntity<GetBatchResult> {
        scope.requireProperty(propertyId)
        val field = body.path("localDate")
        if (checkId.length > 128 || body.size() != 1 || !field.isString) {
            throw ApiFailure(
                400,
                "invalid-parameter",
                "검사 ID와 localDate를 확인하세요.",
            )
        }
        val date =
            try {
                LocalDate.parse(field.asString())
            } catch (_: DateTimeParseException) {
                throw ApiFailure(400, "invalid-parameter", "localDate는 유효한 날짜여야 합니다.")
            }
        val created = schedules.execute(ScheduleBatchCommand(propertyId, checkId, date))
        val record = records.execute(GetBatchQuery(scope, propertyId, checkId))
        val location =
            UriComponentsBuilder
                .fromPath("/api/v1/properties")
                .pathSegment(propertyId, "readiness-checks", checkId)
                .build()
                .encode()
                .toUri()
        return ResponseEntity.status(if (created) 201 else 200).location(location).body(record)
    }
}
