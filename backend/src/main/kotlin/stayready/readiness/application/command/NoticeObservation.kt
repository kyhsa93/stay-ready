package stayready.readiness.application.command

import stayready.platform.application.NoticeRecord
import stayready.platform.application.Snapshot
import stayready.readiness.domain.GuestNotice
import stayready.readiness.domain.Observation

fun Snapshot<NoticeRecord>.toNoticeObservation(): Observation<List<GuestNotice>>? =
    when (this) {
        is Snapshot.Complete -> {
            Observation(
                items.map {
                    GuestNotice(it.operationKey, it.roomId, it.assignmentVersion, it.status, it.noticeId, it.dispatchedAt, it.retryable)
                },
                observedAt,
                sourceVersion,
            )
        }

        Snapshot.Unknown -> {
            null
        }
    }
