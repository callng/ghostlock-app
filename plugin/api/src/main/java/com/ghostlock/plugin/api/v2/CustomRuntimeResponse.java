package com.ghostlock.plugin.api.v2;

public record CustomRuntimeResponse(
        long requestId,
        CapabilityCompletion completion,
        PluginValue payload,
        String reasonCode) {
    public CustomRuntimeResponse {
        if (requestId < 0) throw new IllegalArgumentException("requestId must be nonnegative");
        completion = ApiValidation.nonNull(completion, "completion");
        payload = ApiValidation.nonNull(payload, "payload");
        reasonCode = ApiValidation.stableCode(reasonCode, "reasonCode");
    }
}
