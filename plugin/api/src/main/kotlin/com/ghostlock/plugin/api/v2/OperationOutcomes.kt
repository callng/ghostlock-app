package com.ghostlock.plugin.api.v2

sealed interface OperationOutcome<out T> {
    data class Completed<T>(
        val value: T,
        val effect: ExternalEffectState,
    ) : OperationOutcome<T> {
        init {
            require(effect != ExternalEffectState.UNKNOWN) {
                "completed operation cannot have UNKNOWN effect"
            }
        }
    }

    data class Refused(
        val code: String,
        val message: String,
    ) : OperationOutcome<Nothing> {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
        }
    }

    data class Failed(
        val code: String,
        val message: String,
        val effect: ExternalEffectState,
    ) : OperationOutcome<Nothing> {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
            require(effect != ExternalEffectState.APPLIED) {
                "failed operation cannot report APPLIED effect"
            }
        }
    }

    data class Cancelled(
        val effect: ExternalEffectState,
    ) : OperationOutcome<Nothing> {
        init {
            require(effect != ExternalEffectState.APPLIED) {
                "cancelled operation cannot report APPLIED effect"
            }
        }
    }

    data class Unknown(
        val code: String,
        val message: String,
        val effect: ExternalEffectState,
    ) : OperationOutcome<Nothing> {
        init {
            ApiValidation.stableCode(code, "code")
            ApiValidation.technicalDetail(message)
            require(effect == ExternalEffectState.HELD || effect == ExternalEffectState.UNKNOWN) {
                "unknown operation must have HELD or UNKNOWN effect"
            }
        }
    }
}

enum class OperationTerminal {
    COMPLETED,
    REFUSED,
    FAILED,
    CANCELLED,
    UNKNOWN,
}

data class OperationInvocationId(
    val sequence: Long,
)

data class OperationFact(
    val invocationId: OperationInvocationId,
    val ref: OperationRef,
    val terminal: OperationTerminal,
    val effect: ExternalEffectState,
    val reasonCode: String?,
) {
    init {
        reasonCode?.let { ApiValidation.stableCode(it, "reasonCode") }
        when (terminal) {
            OperationTerminal.COMPLETED -> require(effect != ExternalEffectState.UNKNOWN)
            OperationTerminal.REFUSED -> require(effect == ExternalEffectState.NONE)
            OperationTerminal.FAILED,
            OperationTerminal.CANCELLED,
            -> require(effect != ExternalEffectState.APPLIED)
            OperationTerminal.UNKNOWN -> require(
                effect == ExternalEffectState.HELD || effect == ExternalEffectState.UNKNOWN,
            )
        }
    }
}
