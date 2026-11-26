package com.ghostlock.plugin.api.v2;

import java.util.List;

public record ResolvedPreparationJob(
        PluginJobIdentity identity,
        ExactComponentRef component,
        String jobId,
        List<DeclaredInputRef> inputs,
        List<DeclaredOutputRef> outputs) {
    public ResolvedPreparationJob {
        identity = ApiValidation.nonNull(identity, "identity");
        component = ApiValidation.nonNull(component, "component");
        jobId = ApiValidation.stableCode(jobId, "jobId");
        inputs = ApiValidation.list(inputs, "inputs");
        outputs = ApiValidation.list(outputs, "outputs");
        if (!identity.component().equals(component) || !identity.jobId().equals(jobId)) {
            throw new IllegalArgumentException("resolved job identity mismatch");
        }
        ApiValidation.unique(inputs.stream().map(DeclaredInputRef::inputId).toList(), "input ids");
        ApiValidation.unique(outputs.stream().map(DeclaredOutputRef::outputId).toList(), "output ids");
    }
}
