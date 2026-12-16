package stayready.change.domain

import java.time.Instant

data class PriorGrant(
    val id: String,
    val room: String,
    val version: Long,
    val active: Boolean,
)

data class GrantEvidence(
    val observedAt: Instant,
    val grants: List<PriorGrant>,
)

data class GrantReview(
    val property: String,
    val reservation: String,
    val changeId: String,
    val room: String,
    val version: Long,
    val confirmed: Boolean,
    val generation: Long,
    val alreadyIssued: Boolean = false,
) {
    fun targets(
        evidence: GrantEvidence?,
        at: Instant,
    ): List<PriorGrant>? {
        if (evidence == null || evidence.observedAt > at || evidence.observedAt <= at.minusSeconds(120)) return null
        val grants = evidence.grants.distinct()
        if (grants.distinctBy { it.id }.size != grants.size) return null
        if (grants.any { it.active && (it.version > version || (it.version == version && it.room != room)) }) return null
        return grants.filter { it.active && needsRevocation(it.version, it.room) }
    }

    fun needsRevocation(
        grantVersion: Long,
        grantRoom: String,
    ) = if (confirmed) grantVersion < version else grantVersion == version && grantRoom == room
}
