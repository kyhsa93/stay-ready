package stayready.readiness.interfaces

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckCommandHandler
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.query.GetCheckQuery
import stayready.readiness.application.query.GetCheckQueryHandler
import stayready.readiness.application.query.GetCheckResult

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CheckController(
    private val checks: StartCheckCommandHandler,
    private val records: GetCheckQueryHandler,
) {
    @GetMapping("/api/v1/properties/{propertyId}/reservations/{reservationId}/readiness-checks/{checkId}")
    fun result(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
        @PathVariable checkId: String,
    ) = records.execute(GetCheckQuery(scope, propertyId, reservationId, checkId))

    @PostMapping("/api/v1/properties/{propertyId}/arrivals/{reservationId}/readiness-checks")
    fun start(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
        request: HttpServletRequest,
    ): ResponseEntity<GetCheckResult> {
        scope.requireProperty(propertyId)
        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key.isNullOrBlank() || key.length > 128 || request.inputStream.read() != -1) {
            throw ApiFailure(400, "invalid-parameter", "Idempotency-Key와 빈 본문을 확인하세요.")
        }
        val result = checks.execute(StartCheckCommand(propertyId, reservationId, "manual", key))
        val id =
            when (result) {
                is StartCheckResult.Started -> result.ticket.id
                is StartCheckResult.Replay -> result.id
                StartCheckResult.Ineligible -> throw ApiFailure.missing()
            }
        val location =
            UriComponentsBuilder
                .fromPath("/api/v1/properties")
                .pathSegment(propertyId, "reservations", reservationId, "readiness-checks", id)
                .build()
                .encode()
                .toUri()
        val record = records.execute(GetCheckQuery(scope, propertyId, reservationId, id))
        return ResponseEntity.status(if (result is StartCheckResult.Started) 201 else 200).location(location).body(record)
    }
}
