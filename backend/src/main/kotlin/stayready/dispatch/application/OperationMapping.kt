package stayready.dispatch.application

import stayready.dispatch.domain.OperationRequest
import stayready.dispatch.domain.OperationState

internal fun Command.request() = OperationRequest(property, reservation, kind, basis, target, json, changeId, generation)

internal fun OperationRequest.toCommand() = Command(property, reservation, kind, basis, target, json, changeId, generation)

internal fun OperationState.attempt() = Attempt(key, number, request.toCommand())
