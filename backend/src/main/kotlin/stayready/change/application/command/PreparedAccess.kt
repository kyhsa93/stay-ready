package stayready.change.application.command

import stayready.change.domain.GrantReview

data class PreparedAccess(
    val review: GrantReview,
    val grantId: String,
    val dispatching: Boolean,
    val noticeKey: String?,
    val noticeStatus: String?,
    val noticeGeneration: Long?,
    val noticeId: String?,
    val noticeOwner: String?,
)
