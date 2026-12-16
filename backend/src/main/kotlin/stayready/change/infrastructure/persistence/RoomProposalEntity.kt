package stayready.change.infrastructure.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(name = "room_proposal")
open class RoomProposalEntity {
    @Id
    @Column(name = "proposal_id")
    open lateinit var id: String

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "change_id")
    open lateinit var change: RoomChangeEntity

    @Column(name = "room_id")
    open lateinit var room: String

    @Column(name = "room_label")
    open lateinit var label: String

    @Column(name = "expected_reservation_version")
    open var version: Long = 0

    @Column(name = "check_in_date")
    open lateinit var checkIn: LocalDate

    @Column(name = "check_out_date")
    open lateinit var checkOut: LocalDate

    @Column(name = "proposed_at")
    open lateinit var proposedAt: Instant

    open lateinit var status: String

    @Column(name = "invalidation_reason")
    open var reason: String? = null
}
