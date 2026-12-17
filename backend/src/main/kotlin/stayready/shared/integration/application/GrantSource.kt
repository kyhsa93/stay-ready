package stayready.shared.integration.application

import org.springframework.stereotype.Component
import stayready.shared.http.application.Snapshot

data class GrantRecord(
    val grantId: String,
    val roomId: String,
    val assignmentVersion: Long,
    val status: String,
)

interface GrantSource {
    fun grants(
        propertyId: String,
        reservationId: String,
        assignmentVersion: Long? = null,
    ): Snapshot<GrantRecord>
}

@Component
class GrantPageSize {
    @Volatile
    var limit: Int = 50
        set(value) {
            require(value in 1..100)
            field = value
        }
}
