package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.reporting.application.query.HistoryItem
import stayready.reporting.application.query.HistoryReadPort
import stayready.reporting.application.query.HistoryRecord
import stayready.shared.security.application.ApiFailure

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcHistoryListing(
    private val jdbc: JdbcTemplate,
) : HistoryReadPort {
    override fun exists(
        propertyId: String,
        reservationId: String,
    ) = jdbc
        .queryForList(
            "SELECT 1 FROM arrival WHERE property_id=? AND reservation_id=?",
            Int::class.java,
            propertyId,
            reservationId,
        ).isNotEmpty()

    override fun page(
        propertyId: String,
        reservationId: String,
        after: String?,
        size: Int,
    ): List<HistoryRecord> {
        val rows =
            jdbc.query(
                timeline,
                { rs, _ ->
                    HistoryRecord(
                        rs.getString("cursor_key"),
                        HistoryItem(
                            rs.getTimestamp("occurred_at").toInstant(),
                            rs.getString("kind"),
                            rs.getString("result"),
                            rs.getString("reason"),
                            rs.getString("operation_key"),
                            rs.getString("change_id"),
                            rs.getString("event_id")?.let { rs.notification() },
                        ),
                    )
                },
                propertyId,
                reservationId,
                propertyId,
                reservationId,
                propertyId,
                reservationId,
                propertyId,
                after,
                after,
                if (after == null) size else size + 1,
            )
        if (after == null) return rows
        if (rows.firstOrNull()?.id != after) throw ApiFailure(400, "invalid-parameter", "이력 커서를 확인하세요.")
        return rows.drop(1)
    }

    private val timeline =
        """
        WITH audit AS (
            SELECT history_id,occurred_at,kind,result,reason,operation_key,change_id,
                ROW_NUMBER() OVER (PARTITION BY kind,occurred_at,result ORDER BY history_id DESC) AS sequence_no
            FROM reservation_history WHERE property_id=? AND reservation_id=?
        ), external_events AS (
            SELECT producer,event_id,event_type,received_at,JSON_VALUE(envelope_json,'$.data.operationKey') AS op
            FROM event_inbox
            WHERE property_id=? AND producer IN ('pms','access','messaging')
              AND JSON_VALUE(envelope_json,'$.data.reservationId')=?
            UNION ALL
            SELECT e.producer,e.event_id,e.event_type,e.received_at,NULL
            FROM audit a JOIN event_inbox e ON e.producer='housekeeping' AND e.event_id=a.reason
            WHERE a.kind='room-event-link' AND e.property_id=?
        ), manual AS (
            SELECT finished_at,COALESCE(verdict,status) AS result,COUNT(*) AS total
            FROM readiness_check WHERE reservation_id=? AND trigger_kind='manual'
              AND property_id=?
            GROUP BY finished_at,COALESCE(verdict,status)
        ), visible AS (
            SELECT CAST(a.history_id AS CHAR) AS cursor_key,a.occurred_at,a.kind,a.result,a.reason,a.operation_key,a.change_id,
                a.history_id,NULL AS source,NULL AS eid
            FROM audit a LEFT JOIN manual m ON a.occurred_at=m.finished_at AND a.result=m.result
            WHERE a.kind<>'room-event-link'
              AND NOT (a.kind='room-change' AND a.result='rechecking')
              AND (a.kind<>'recheck' OR a.result='failed' OR a.sequence_no<=m.total)
              AND NOT EXISTS (
                SELECT 1 FROM external_events x WHERE
                    (a.kind='reservation' AND a.result='cancelled' AND x.event_type='ReservationCancelled') OR
                    (a.result='succeeded' AND x.op=a.operation_key AND x.event_type=CASE a.kind
                        WHEN 'assignment-change' THEN 'AssignmentChanged'
                        WHEN 'access-grant' THEN 'AccessGrantPrepared'
                        WHEN 'access-revocation' THEN 'AccessGrantRevoked'
                        WHEN 'guest-notice' THEN 'GuestNoticeDispatched'
                    END)
              )
            UNION ALL
            SELECT CONCAT(producer,':',event_id),received_at,'external-event','received',NULL,NULL,NULL,
                0,producer,event_id FROM external_events
        ), ordered AS (
            SELECT *,ROW_NUMBER() OVER (ORDER BY occurred_at DESC,history_id DESC,source,eid) AS position_no
            FROM visible
        )
        SELECT v.cursor_key,v.occurred_at,v.kind,v.result,v.reason,v.operation_key,v.change_id,$NOTIFICATION_FIELDS
        FROM ordered v LEFT JOIN event_inbox e ON e.producer=v.source AND e.event_id=v.eid
        WHERE ? IS NULL OR v.position_no >= (SELECT position_no FROM ordered WHERE cursor_key=?)
        ORDER BY v.position_no LIMIT ?
        """.trimIndent()
}
