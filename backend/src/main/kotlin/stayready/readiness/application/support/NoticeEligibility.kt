package stayready.readiness.application.support

import stayready.readiness.domain.Assessment

internal fun Assessment.onlyNoticeMissing() =
    conditions.getValue("notice").reasonCode == "notice-missing" &&
        listOf("reservation", "assignment", "housekeeping", "access").all { conditions.getValue(it).status == "met" }
