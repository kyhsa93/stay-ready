package stayready.dispatch.application.command

import org.springframework.stereotype.Component
import stayready.dispatch.application.Command
import tools.jackson.databind.json.JsonMapper

@Component
class BuildGuestNoticeService(
    private val mapper: JsonMapper,
) {
    fun create(
        property: String,
        reservation: String,
        version: Long,
        room: String,
        changeId: String? = null,
        generation: Long? = null,
    ): Command {
        val payload = mapOf("reservationId" to reservation, "assignmentVersion" to version, "roomId" to room, "noticeKind" to "room-change")
        return Command(property, reservation, "guest-notice", version, room, mapper.writeValueAsString(payload), changeId, generation)
    }
}
