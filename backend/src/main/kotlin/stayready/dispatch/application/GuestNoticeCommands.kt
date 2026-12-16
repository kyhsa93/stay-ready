package stayready.dispatch.application

import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

@Component
class GuestNoticeCommands(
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
