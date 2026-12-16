package stayready.reporting.application.command

import stayready.platform.application.bus.Command
import stayready.reporting.domain.ReferenceProblem
import stayready.reporting.domain.ReviewObservation
import stayready.reporting.domain.ReviewSample

data class RunEvaluationCommand(
    val runId: String,
    val propertyId: String,
    val comparisonId: String,
    val samples: List<ReviewSample>,
    val problems: List<ReferenceProblem>,
    val observations: List<ReviewObservation>,
    val method: String = "exception-review",
) : Command<String>
