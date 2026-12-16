package stayready.change.infrastructure.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "proposal_approval")
open class ApprovalEntity {
    @Id
    @Column(name = "proposal_id")
    open lateinit var proposalId: String

    @Column(name = "approved_by")
    open lateinit var actor: String

    @Column(name = "approved_at")
    open lateinit var at: Instant
}
