package stayready.readiness.application.command

import stayready.dispatch.application.Command
import java.time.ZoneId

interface NoticeState {
    fun changing(
        property: String,
        reservation: String,
    ): Boolean

    fun owns(
        command: Command,
        key: String,
    ): Boolean

    fun currentZone(
        command: Command,
        reservationVersion: Long,
    ): ZoneId?
}
