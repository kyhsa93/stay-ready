package stayready.readiness.application.command

import stayready.readiness.domain.AccessGrant
import stayready.readiness.domain.Observation
import stayready.shared.http.application.Snapshot
import stayready.shared.integration.application.GrantRecord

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
