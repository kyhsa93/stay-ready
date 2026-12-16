package stayready.dispatch.infrastructure.persistence
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.dispatch.application.command.ScheduledOperationLock
import stayready.dispatch.application.event.OperationTransitionedEvent
import stayready.dispatch.application.toCommand
import stayready.dispatch.domain.Operation
import stayready.dispatch.domain.OperationBasis
import stayready.dispatch.domain.OperationRepository
import stayready.dispatch.domain.OperationRequest
import stayready.dispatch.domain.OperationState
import java.sql.Timestamp

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationRepositoryImpl(
    private val jdbc: JdbcTemplate,
    private val events: ApplicationEventPublisher,
) : OperationRepository,
    ScheduledOperationLock {
    override fun lockKeys(
        property: String,
        reservation: String,
    ) = jdbc
        .queryForList(
            "SELECT operation_key FROM operation WHERE property_id=? AND reservation_id=? AND status='scheduled' FOR UPDATE",
            String::class.java,
            property,
            reservation,
        ).requireNoNulls()

    override fun lockBasis(
        property: String,
        reservation: String,
    ) = jdbc
        .query(
            "SELECT reservation_version,assignment_version,room_id,check_generation,reservation_status FROM arrival " +
                "WHERE property_id=? AND reservation_id=? FOR UPDATE",
            { rs, _ ->
                OperationBasis(rs.getLong(1), rs.getObject(2) as Long?, rs.getString(3), rs.getLong(4), rs.getString(5) == "cancelled")
            },
            property,
            reservation,
        ).singleOrNull()

    override fun findOperationKey(
        property: String,
        reservation: String,
        kind: String,
        basis: Long,
        target: String,
    ): String? =
        jdbc
            .queryForList(
                "SELECT operation_key FROM operation WHERE property_id=? AND reservation_id=? AND kind=? " +
                    "AND basis_version=? AND target_ref=? FOR UPDATE",
                String::class.java,
                property,
                reservation,
                kind,
                basis,
                target,
            ).singleOrNull()

    override fun samePayload(
        key: String,
        json: String,
    ) = jdbc.queryForObject(
        "SELECT JSON_REMOVE(request_json,'$._checkGeneration')=CAST(? AS JSON) FROM operation WHERE operation_key=?",
        Boolean::class.java,
        json,
        key,
    ) == true

    override fun findScheduledOperations(
        property: String,
        reservation: String,
    ) = lockKeys(property, reservation).map { requireNotNull(findOperationByKey(it)) }

    override fun candidates() =
        jdbc
            .queryForList(
                "SELECT operation_key FROM operation WHERE status IN (" +
                    "'in-flight','unknown','transient-failure','scheduled') " +
                    "ORDER BY updated_at,operation_key",
                String::class.java,
            ).requireNoNulls()

    override fun findOperationByKey(key: String): Operation? {
        val (p, r, changeId) =
            jdbc
                .query(
                    "SELECT property_id,reservation_id,IF(kind IN ('assignment-change','access-grant','guest-notice'),change_id,NULL) " +
                        "FROM operation WHERE operation_key=?",
                    { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getString(3)) },
                    key,
                ).singleOrNull() ?: return null
        val state = lockBasis(p, r) ?: return null
        if (changeId != null) {
            jdbc.queryForList(
                "SELECT change_id FROM change_case WHERE property_id=? AND reservation_id=? AND change_id=? FOR UPDATE",
                String::class.java,
                p,
                r,
                changeId,
            )
        }
        val command =
            jdbc
                .query(
                    "SELECT kind,basis_version,target_ref,JSON_REMOVE(request_json,'$._checkGeneration'),change_id," +
                        "JSON_UNQUOTE(JSON_EXTRACT(request_json,'$._checkGeneration')) FROM operation WHERE operation_key=? FOR UPDATE",
                    { rs, _ ->
                        OperationRequest(
                            p,
                            r,
                            rs.getString(1),
                            rs.getLong(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            rs
                                .getString(6)
                                ?.toLongOrNull(),
                        )
                    },
                    key,
                ).single()
        return jdbc
            .query(
                "SELECT a.attempt_no,a.status,a.scheduled_at,o.updated_at,a.reason_code,a.handed_off_at,a.finished_at,o.result_json " +
                    "FROM operation_attempt a JOIN operation o USING(operation_key) WHERE operation_key=? " +
                    "ORDER BY a.attempt_no DESC LIMIT 1 FOR UPDATE",
                { rs, _ ->
                    Operation.restore(
                        OperationState(
                            key,
                            command,
                            state,
                            rs.getTimestamp(3).toInstant(),
                            rs.getTimestamp(4).toInstant(),
                            rs.getLong(1),
                            rs.getString(2),
                            rs.getTimestamp(6)?.toInstant(),
                            rs.getTimestamp(7)?.toInstant(),
                            rs.getString(5),
                            rs.getString(8),
                        ),
                    )
                },
                key,
            ).singleOrNull()
    }

    override fun saveOperation(operation: Operation) {
        val previous = operation.stored
        val row = operation.state
        if (previous == row && operation.transitions.isEmpty()) return
        val updated = Timestamp.from(row.updated)
        with(row.request) {
            if (previous == null) {
                jdbc.update(
                    "INSERT INTO operation(operation_key,property_id,reservation_id,change_id,kind,basis_version,target_ref," +
                        "request_json,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?," +
                        "JSON_SET(CAST(? AS JSON),'$._checkGeneration',?),?,?,?)",
                    row.key,
                    property,
                    reservation,
                    changeId,
                    kind,
                    basis,
                    target,
                    json,
                    generation,
                    row.status,
                    updated,
                    updated,
                )
            } else {
                if (previous.request != row.request) {
                    jdbc.update(
                        "UPDATE operation SET change_id=?,request_json=" +
                            "JSON_SET(CAST(? AS JSON),'$._checkGeneration',?) WHERE operation_key=?",
                        changeId,
                        json,
                        generation,
                        row.key,
                    )
                }
                jdbc
                    .update(
                        "UPDATE operation SET status=?,result_json=?,updated_at=? WHERE operation_key=?",
                        row.status,
                        row.resultJson,
                        updated,
                        row.key,
                    )
            }
        }
        with(row) {
            val statement =
                if (previous?.number != number) {
                    "INSERT INTO operation_attempt(status,scheduled_at,handed_off_at,finished_at," +
                        "reason_code,operation_key,attempt_no) VALUES(?,?,?,?,?,?,?)"
                } else {
                    "UPDATE operation_attempt SET status=?,scheduled_at=?,handed_off_at=?,finished_at=?," +
                        "reason_code=? WHERE operation_key=? AND attempt_no=?"
                }
            jdbc
                .update(
                    statement,
                    status,
                    Timestamp.from(scheduled),
                    handedOff?.let(Timestamp::from),
                    finished?.let(Timestamp::from),
                    reason,
                    key,
                    number,
                )
        }
        for ((at, transition) in operation.transitions) {
            events
                .publishEvent(
                    OperationTransitionedEvent(
                        row.key,
                        row.request.toCommand(),
                        at,
                        transition.status,
                        transition.reason,
                        transition.blockedStep,
                    ),
                )
        }
        operation.saved()
    }
}
