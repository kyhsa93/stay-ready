package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.query.CheckReadPort
import stayready.readiness.application.query.GetCheckResult
import stayready.readiness.application.support.ConditionView
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcCheckDetails(
    private val jdbc: JdbcTemplate,
    private val tx: Transactions,
) : CheckReadPort {
    override fun find(
        propertyId: String,
        reservationId: String,
        checkId: String,
    ): GetCheckResult =
        tx.snapshot {
            val record =
                jdbc
                    .query(
                        "SELECT status,requested_at,finished_at,verdict,error_code,superseded_by FROM readiness_check " +
                            "WHERE property_id=? AND reservation_id=? AND check_id=?",
                        { rs, _ ->
                            val status = rs.getString("status")
                            GetCheckResult(
                                checkId,
                                status,
                                rs.getTimestamp("requested_at").toInstant(),
                                checkedAt = if (status == "completed") rs.getTimestamp("finished_at").toInstant() else null,
                                readiness = rs.getString("verdict"),
                                reasonCode = rs.getString("error_code"),
                                supersededByCheckId = rs.getString("superseded_by"),
                            )
                        },
                        propertyId,
                        reservationId,
                        checkId,
                    ).singleOrNull() ?: throw ApiFailure.missing()
            if (record.status != "completed" || record.readiness == "excluded") return@snapshot record
            val conditions =
                jdbc
                    .query(
                        "SELECT condition_kind,status,reason_code,last_confirmed_at FROM condition_observation WHERE check_id=?",
                        { rs, _ -> rs.getString(1) to ConditionView(rs.getString(2), rs.getString(3), rs.getTimestamp(4)?.toInstant()) },
                        checkId,
                    ).toMap()
            val evidence =
                listOf("reservation", "assignment", "housekeeping", "access", "notice").associateWith { kind ->
                    conditions[kind] ?: ConditionView("unknown", "source-unavailable", null)
                }
            record.copy(conditions = evidence)
        }
}
