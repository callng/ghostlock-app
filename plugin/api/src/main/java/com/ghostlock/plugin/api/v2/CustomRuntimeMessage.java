package com.ghostlock.plugin.api.v2;

public record CustomRuntimeMessage(long requestId, String methodId, PluginValue payload) {
    public CustomRuntimeMessage {
        if (requestId < 0) throw new IllegalArgumentException("requestId must be nonnegative");
        methodId = ApiValidation.stableCode(methodId, "methodId");
        payload = ApiValidation.nonNull(payload, "payload");
    }
}
