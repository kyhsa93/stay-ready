package stayready.readiness.infrastructure.persistence

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.readiness.application.event.CheckConcludedEvent
import stayready.readiness.domain.CheckBasis
import stayready.readiness.domain.CheckFindings
import stayready.readiness.domain.CheckStatus
import stayready.readiness.domain.CheckWindow
import stayready.readiness.domain.FinishedCheck
import stayready.readiness.domain.OpenProblem
import stayready.readiness.domain.PendingCheck
import stayready.readiness.domain.ReadinessCase
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.shared.cqrs.application.EventBus
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReadinessCaseRepositoryImpl(
    private val jdbc: JdbcTemplate,
    private val events: EventBus,
    private val mapper: JsonMapper,
) : ReadinessCaseRepository {
    override fun lockCase(
        property: String,
        reservation: String,
    ) = load(property, reservation, false)

    override fun lockCaseWithProblems(
        property: String,
        reservation: String,
    ) = load(property, reservation, true)

    private fun load(
        property: String,
        reservation: String,
        includeProblems: Boolean,
    ): ReadinessCase? {
        val (basis, confirmed) =
            jdbc
                .query(
                    "SELECT check_generation,reservation_version,assignment_version,reservation_status FROM arrival " +
                        "WHERE property_id=? AND reservation_id=? FOR UPDATE",
                    { rs, _ ->
                        CheckBasis(rs.getLong(1), rs.getLong(2), rs.getObject(3) as Long?, rs.getString(4) == "cancelled") to
                            (
                                rs.getString(4) ==
                                    "confirmed"
                            )
                    },
                    property,
                    reservation,
                ).singleOrNull() ?: return null
        val problems =
            if (includeProblems) {
                jdbc.query(
                    "SELECT problem_id,target_key,reason_code,opened_at FROM readiness_problem " +
                        "WHERE property_id=? AND reservation_id=? AND closed_at IS NULL FOR UPDATE",
                    { rs, _ -> OpenProblem(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()) },
                    property,
                    reservation,
                )
            } else {
                emptyList()
            }
        return ReadinessCase.restore(property, reservation, basis, confirmed, problems)
    }

    override fun findManualCheck(
        property: String,
        reservation: String,
        key: String,
    ) = jdbc
        .queryForList(
            "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND request_key=? FOR UPDATE",
            String::class.java,
            property,
            reservation,
            key,
        ).singleOrNull()

    override fun findScheduledCheck(
        property: String,
        reservation: String,
        id: String,
    ) = jdbc
        .queryForList(
            "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND check_id=? FOR UPDATE",
            String::class.java,
            property,
            reservation,
            id,
        ).singleOrNull()

    override fun findWindow(
        property: String,
        reservation: String,
    ) = jdbc
        .query(
            "SELECT a.check_in_date,p.time_zone,a.readiness FROM arrival a JOIN property p ON p.property_id=a.property_id " +
                "WHERE a.property_id=? AND a.reservation_id=?",
            { rs, _ -> CheckWindow(rs.getDate(1).toLocalDate(), ZoneId.of(rs.getString(2)), rs.getString(3)) },
            property,
            reservation,
        ).singleOrNull()

    override fun lockStatus(
        property: String,
        reservation: String,
        id: String,
        generation: Long,
    ) = jdbc
        .query(
            "SELECT status,trigger_kind FROM readiness_check WHERE check_id=? AND property_id=? AND reservation_id=? AND generation=? FOR UPDATE",
            { row, _ -> CheckStatus(row.getString("status"), row.getString("trigger_kind") == "scheduled") },
            id,
            property,
            reservation,
            generation,
        ).singleOrNull()

    override fun findCheckByGeneration(
        property: String,
        reservation: String,
        generation: Long,
    ) = jdbc
        .queryForList(
            "SELECT check_id FROM readiness_check WHERE property_id=? AND reservation_id=? AND generation=? FOR UPDATE",
            String::class.java,
            property,
            reservation,
            generation,
        ).singleOrNull()

    override fun saveReadinessCase(case: ReadinessCase) {
        val property = case.property
        val reservation = case.reservation
        case.pending?.let { insert(property, reservation, it) }
        case.finished?.let { finish(property, reservation, it) }
        case.exclusion?.let {
            jdbc.update(
                "UPDATE arrival SET reservation_status=?,readiness=?,priority=?,reservation_version=?," +
                    "row_version=row_version+1 WHERE property_id=? AND reservation_id=?",
                it.status,
                it.readiness,
                it.priority,
                it.version,
                property,
                reservation,
            )
        }
        for ((id, at) in case.changes.closed) {
            jdbc.update(
                "UPDATE readiness_problem SET closed_at=? WHERE property_id=? AND reservation_id=? AND problem_id=? AND closed_at IS NULL",
                Timestamp.from(at),
                property,
                reservation,
                id,
            )
        }
        case.changes.opened?.let {
            jdbc.update(
                "INSERT INTO readiness_problem(problem_id,property_id,reservation_id,target_key,reason_code,opened_at) " +
                    "VALUES(?,?,?,?,?,?)",
                it.id,
                property,
                reservation,
                it.target,
                it.reason,
                Timestamp.from(it.openedAt),
            )
        }
    }

    private fun insert(
        property: String,
        reservation: String,
        pending: PendingCheck,
    ) {
        val ticket = pending.identity
        jdbc.update(
            "UPDATE arrival SET check_generation=?,row_version=row_version+1 WHERE property_id=? AND reservation_id=?",
            ticket.generation,
            property,
            reservation,
        )
        jdbc.update(
            "INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,request_key," +
                "assignment_version,notice_id,requested_at,status) VALUES (?,?,?,?,?,?,?,?,?,?)",
            ticket.id,
            property,
            reservation,
            ticket.generation,
            pending.request.trigger,
            pending.request.key,
            ticket.assignment,
            pending.request.noticeId,
            Timestamp.from(pending.at),
            pending.status,
        )
    }

    private fun finish(
        property: String,
        reservation: String,
        check: FinishedCheck,
    ) {
        val now = Timestamp.from(check.at)
        if (check.priority != null) {
            jdbc.update(
                "UPDATE arrival SET readiness=?,priority=?,last_checked_at=?,row_version=row_version+1 " +
                    "WHERE property_id=? AND reservation_id=?",
                check.verdict,
                check.priority,
                now,
                property,
                reservation,
            )
        }
        jdbc.update(
            "UPDATE readiness_check SET status=?,verdict=?,finished_at=?,error_code=?,superseded_by=? WHERE check_id=?",
            check.status,
            check.verdict,
            now,
            check.error,
            check.replacement,
            check.id,
        )
        check.findings?.let { storeEvidence(property, reservation, check, it) }
        events
            .publish(
                CheckConcludedEvent(property, reservation, check.at, check.conclusion.result, check.conclusion.reason, check.scheduled),
            )
    }

    private fun storeEvidence(
        property: String,
        reservation: String,
        check: FinishedCheck,
        findings: CheckFindings,
    ) {
        findings.noticeId?.let {
            jdbc.update("UPDATE readiness_check SET notice_id=? WHERE check_id=? AND notice_id IS NULL", it, check.id)
        }
        findings.booking?.let {
            jdbc.update(
                "UPDATE arrival SET reservation_version=?,assignment_version=?,room_id=?,required_room_grade=?,check_in_at=?," +
                    "check_in_date=?,check_out_date=?,reservation_status=? WHERE property_id=? AND reservation_id=?",
                it.reservationVersion,
                it.assignmentVersion,
                findings.room,
                it.requiredRoomGrade,
                Timestamp.from(it.checkInAt),
                findings.arrivalDate,
                it.checkOutDate,
                it.status,
                property,
                reservation,
            )
        }
        for (row in findings.observations(reservation, check.at)) {
            jdbc.update(
                "INSERT INTO condition_observation(check_id,condition_kind,status,reason_code,source_id,source_version," +
                    "observed_at,last_confirmed_at,evidence_json) VALUES (?,?,?,?,?,?,?,?,?)",
                check.id,
                row.kind,
                row.status,
                row.reason,
                row.sourceId,
                row.version,
                Timestamp.from(row.observedAt),
                row.confirmedAt?.let(Timestamp::from),
                row.evidence?.let(mapper::writeValueAsString),
            )
        }
    }
}
