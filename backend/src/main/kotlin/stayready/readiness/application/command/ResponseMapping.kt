package stayready.readiness.application.command

import stayready.readiness.application.support.ConditionView
import stayready.readiness.application.support.ResponseAssessment
import stayready.readiness.domain.Assessment

internal fun Assessment.toResponseAssessment() =
    ResponseAssessment(
        readiness,
        conditions.mapValues { (_, value) -> ConditionView(value.status, value.reasonCode, value.lastConfirmedAt) },
    )
