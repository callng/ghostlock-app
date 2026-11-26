package com.ghostlock.plugin.api.v2;

import java.util.Optional;

public record CapabilityResult(
        CapabilityCompletion completion,
        PluginValue value,
        String stableReasonCode,
        Optional<PluginMessageRef> message) {
    public CapabilityResult {
        completion = ApiValidation.nonNull(completion, "completion");
        value = ApiValidation.nonNull(value, "value");
        stableReasonCode = ApiValidation.stableCode(stableReasonCode, "stableReasonCode");
        message = ApiValidation.optional(message, "message");
    }
}
