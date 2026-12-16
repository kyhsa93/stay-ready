package stayready.change.application.command

import stayready.change.domain.GrantReview
import java.time.LocalDate

data class AccessPreparation(
    val review: GrantReview,
    val checkIn: LocalDate,
    val checkOut: LocalDate,
    val preparing: Boolean,
    val status: String?,
    val generation: Long?,
) {
    fun needsScheduling() =
        status == null || (
            status !in setOf("succeeded", "permanent-failure") && generation != null && generation < review.generation
        )

    fun payload() =
        mapOf(
            "reservationId" to review.reservation,
            "assignmentVersion" to review.version,
            "roomId" to review.room,
            "checkInDate" to checkIn.toString(),
            "checkOutDate" to checkOut.toString(),
        )
}
