package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import stayready.dispatch.application.Command
import stayready.readiness.application.query.NoticeStateQuery
import java.time.ZoneId

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class JdbcNoticeState(
    private val jdbc: JdbcTemplate,
) : NoticeStateQuery {
    override fun changing(
        property: String,
        reservation: String,
    ) = jdbc
        .queryForList(
            "SELECT 1 FROM change_case WHERE property_id=? AND reservation_id=? AND stage NOT IN ('completed','cancelled') LIMIT 1 FOR UPDATE",
            Int::class.java,
            property,
            reservation,
        ).isNotEmpty()

    override fun owns(
        command: Command,
        key: String,
    ) = jdbc
        .queryForList(
            "SELECT 1 FROM operation WHERE operation_key=? AND property_id=? AND reservation_id=? AND kind='guest-notice' " +
                "AND basis_version=? AND target_ref=? AND change_id IS NULL " +
                "AND status IN ('transient-failure','scheduled','in-flight','unknown','cancelled') FOR UPDATE",
            Int::class.java,
            key,
            command.property,
            command.reservation,
            command.basis,
            command.target,
        ).isNotEmpty()

    override fun currentZone(
        command: Command,
        reservationVersion: Long,
    ): ZoneId? =
        jdbc
            .query(
                "SELECT time_zone FROM property JOIN arrival USING(property_id) WHERE property_id=? AND reservation_id=? " +
                    "AND reservation_version=? AND reservation_status='confirmed' AND assignment_version=? AND room_id=?",
                { rs, _ -> ZoneId.of(rs.getString(1)) },
                command.property,
                command.reservation,
                reservationVersion,
                command.basis,
                command.target,
            ).singleOrNull()
}
