package com.pass.admin.infrastructure.clients

import com.pass.admin.application.port.TargetFailure
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalFailureKind

/**
 * One call to another server, its failure sorted into [TargetFailure] (01 6.3). A 401/403 from a target means our own call
 * table is wrong, so it is a FAILED call, not the operator's refusal.
 */
internal fun <T> targetCall(target: String, block: () -> T): T = try { block() } catch (failure: InternalCallFailure) {
    val status = failure.status
    val kind = when {
        failure.kind == InternalFailureKind.NOT_SENT -> TargetFailure.Kind.NOT_SENT
        failure.kind == InternalFailureKind.UNKNOWN -> TargetFailure.Kind.UNKNOWN
        failure.kind == InternalFailureKind.REJECTED && status != 401 && status != 403 -> TargetFailure.Kind.REJECTED
        failure.kind == InternalFailureKind.RATE_LIMITED -> TargetFailure.Kind.REJECTED
        else -> TargetFailure.Kind.FAILED
    }
    throw TargetFailure(kind, target, status, failure.problem?.code)
}
