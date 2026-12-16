package stayready.change.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import stayready.change.application.command.ApproveRoomCommand
import stayready.change.application.command.ApproveRoomCommandHandler
import stayready.change.application.command.ApproveRoomResult
import stayready.change.application.query.GetApprovalQuery
import stayready.change.application.query.GetApprovalQueryHandler
import stayready.change.domain.Refusal
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import tools.jackson.databind.JsonNode
import java.time.Instant

data class ApprovalResponse(
    val changeId: String,
    val proposalId: String,
    val roomId: String,
    val expectedReservationVersion: Long,
    val approvedAt: Instant,
    val changeHref: String,
)

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ApprovalController(
    private val records: GetApprovalQueryHandler,
    private val approvals: ApproveRoomCommandHandler,
) {
    @GetMapping("/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval")
    fun approval(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable changeId: String,
        @PathVariable proposalId: String,
    ): ApprovalResponse {
        val record = records.execute(GetApprovalQuery(scope, propertyId, changeId, proposalId))
        val href = changePath(propertyId, changeId).build().encode().toUriString()
        return ApprovalResponse(changeId, proposalId, record.room, record.expectedVersion, record.approvedAt, href)
    }

    @PutMapping("/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval")
    fun approve(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable changeId: String,
        @PathVariable proposalId: String,
        @RequestBody body: JsonNode,
    ): ResponseEntity<ApprovalResponse> {
        scope.requireProperty(propertyId)
        val version = body.path("expectedReservationVersion")
        if (!version.isIntegralNumber || !version.canConvertToLong() || version.asLong() < 0) {
            throw ApiFailure(400, "invalid-parameter", "올바른 예약 버전이 필요합니다.")
        }
        val request = ApproveRoomCommand(propertyId, changeId, proposalId, version.asLong(), scope.actor)
        val result = approvals.execute(request)
        if (result is ApproveRoomResult.Rejected) {
            val status = if (result.reason == Refusal.UNKNOWN) 503 else 409
            throw ApiFailure(status, result.reason.code, "승인할 수 없습니다. 최신 예약과 후보 상태를 확인하세요.")
        }
        check(result is ApproveRoomResult.Accepted)
        val path = changePath(propertyId, changeId)
        val href = path.build().encode().toUriString()
        val location =
            path
                .pathSegment("proposals", proposalId, "approval")
                .build()
                .encode()
                .toUri()
        val response = ApprovalResponse(changeId, proposalId, result.room, request.expectedVersion, result.at, href)
        return ResponseEntity.status(if (result.created) 201 else 200).location(location).body(response)
    }

    private fun changePath(
        propertyId: String,
        changeId: String,
    ) = UriComponentsBuilder.fromPath("/api/v1/properties").pathSegment(propertyId, "room-changes", changeId)
}
