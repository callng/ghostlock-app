package com.ghostlock.plugin.api.v2;

import java.util.Optional;

public record PreparationResult(
        DomainCompletion completion,
        long inputRevision,
        PublishedOutputSet outputs,
        String reasonCode,
        Optional<PluginMessageRef> message) {
    public PreparationResult {
        completion = ApiValidation.nonNull(completion, "completion");
        if (inputRevision < 0) throw new IllegalArgumentException("inputRevision must be nonnegative");
        outputs = ApiValidation.nonNull(outputs, "outputs");
        reasonCode = ApiValidation.stableCode(reasonCode, "reasonCode");
        message = ApiValidation.optional(message, "message");
    }
}
