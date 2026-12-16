package stayready.change.infrastructure.persistence

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.Instant

@Entity
@Table(name = "change_case")
open class RoomChangeEntity {
    @OneToMany(mappedBy = "change", cascade = [CascadeType.PERSIST, CascadeType.MERGE])
    open var proposals: MutableList<RoomProposalEntity> = mutableListOf()

    @Id
    @Column(name = "change_id")
    open lateinit var id: String

    @Column(name = "property_id")
    open lateinit var property: String

    @Column(name = "reservation_id")
    open lateinit var reservation: String

    @Column(name = "problem_id")
    open lateinit var problemId: String

    @Column(name = "original_room_id")
    open var originalRoom: String? = null

    open lateinit var stage: String

    @Column(name = "blocked_reason")
    open var blockedReason: String? = null

    @Column(name = "confirmed_assignment_version")
    open var confirmedAssignmentVersion: Long? = null

    @Column(name = "notice_id")
    open var noticeId: String? = null

    @Column(name = "last_applied_generation")
    open var lastAppliedGeneration: Long = 0

    @Version
    @Column(name = "row_version")
    open var version: Long? = null

    @Column(name = "created_at")
    open lateinit var createdAt: Instant

    @Column(name = "updated_at")
    open lateinit var updatedAt: Instant
}
