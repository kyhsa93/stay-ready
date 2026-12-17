package stayready.readiness.application.support

import java.time.Duration
import java.time.Instant

data class ResponseAssessment(
    val readiness: String,
    val conditions: Map<String, ConditionView>,
)

data class ResponseAdvice(
    val priority: String,
    val recommendedAction: String?,
    val reasonCodes: List<String>,
)

object ResponsePolicy {
    private val normal = ResponseAdvice("normal", null, emptyList())

    fun recommend(
        assessment: ResponseAssessment,
        checkInAt: Instant,
        now: Instant,
        blockedReason: String? = null,
        notifiedRoomFault: Boolean = false,
        assigneeMissing: Boolean = false,
    ): ResponseAdvice {
        if (assessment.readiness == "excluded") return normal
        val conditions = assessment.conditions
        val missing = assigneeMissing && conditions["housekeeping"]?.status == "unmet"
        val reasons =
            conditions.values.filter { it.status != "met" }.mapNotNull { it.reasonCode } +
                listOfNotNull("assignee-missing".takeIf { missing })
        if (blockedReason != null) {
            return ResponseAdvice("urgent", blockedAction(blockedReason), (listOf(blockedReason) + reasons).distinct())
        }
        if (notifiedRoomFault || (conditions["assignment"]?.reasonCode == "out-of-service" && conditions["notice"]?.status == "met")) {
            return ResponseAdvice("urgent", "이전 권한 회수 확인 및 대체 객실 검토", (listOf("out-of-service") + reasons).distinct())
        }
        if (assessment.readiness == "ready") return normal
        val remaining = Duration.between(now, checkInAt)
        val housekeeping = conditions["housekeeping"]
        val priority =
            when {
                remaining <= Duration.ofMinutes(30) -> "urgent"

                remaining >= Duration.ofHours(2) && housekeeping?.status == "unmet" &&
                    conditions.all { (key, value) -> key == "housekeeping" || value.status == "met" } -> "normal"

                else -> "watch"
            }
        val action =
            when {
                conditions["reservation"]?.status != "met" -> {
                    "예약 원본 재확인"
                }

                conditions["assignment"]?.status == "unmet" -> {
                    "대체 객실 검토"
                }

                conditions["assignment"]?.status == "unknown" -> {
                    "객실 배정과 사용 가능 여부 재확인"
                }

                housekeeping?.status == "unknown" -> {
                    "정비 상태 재조회"
                }

                missing -> {
                    "정비 담당자 지정 후 완료 요청"
                }

                housekeeping?.status == "unmet" -> {
                    if (priority == "normal") {
                        null
                    } else {
                        when (housekeeping.reasonCode) {
                            "cleaning-incomplete" -> "담당자에게 청소 완료 요청"
                            "inspection-incomplete" -> "담당자에게 검수 완료 요청"
                            else -> "정비 담당자 확인"
                        }
                    }
                }

                conditions["access"]?.reasonCode == "previous-grant-not-revoked" -> {
                    "이전 권한 회수 확인"
                }

                conditions["access"]?.status != "met" -> {
                    "현재 배정의 출입 권한 확인"
                }

                else -> {
                    "최신 객실 안내 발송 기록 조회"
                }
            }
        return ResponseAdvice(priority, action, reasons.distinct())
    }

    private fun blockedAction(reason: String): String =
        when (reason) {
            "no-eligible-room" -> "가용 객실 확보 후 후보 재조회"
            "candidate-source-unknown" -> "객실과 정비 원본 재조회"
            "assignment-superseded" -> "최신 배정 확인 후 재검사"
            "permanent-failure" -> "자동 재시도 중단 및 담당자 확인"
            "unknown" -> "처리 결과 조회 후 후속 작업 검토"
            else -> "보류 사유와 작업 이력 확인"
        }
}
