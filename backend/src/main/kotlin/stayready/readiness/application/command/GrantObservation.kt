package stayready.readiness.application.command

import stayready.platform.application.GrantRecord
import stayready.platform.application.Snapshot
import stayready.readiness.domain.AccessGrant
import stayready.readiness.domain.Observation

fun Snapshot<GrantRecord>.toGrantObservation(): Observation<List<AccessGrant>>? =
    when (this) {
        is Snapshot.Complete -> {
            Observation(
                items.map { AccessGrant(it.grantId, it.roomId, it.assignmentVersion, it.status) },
                observedAt,
                sourceVersion,
            )
        }

        Snapshot.Unknown -> {
            null
        }
    }
