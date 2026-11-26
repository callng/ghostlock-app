package com.ghostlock.plugin.api.v2;

import java.util.UUID;

public record PluginJobIdentity(
        UUID instanceId,
        ExactComponentRef component,
        String jobId,
        long catalogGeneration) {
    public PluginJobIdentity {
        instanceId = ApiValidation.nonNull(instanceId, "instanceId");
        component = ApiValidation.nonNull(component, "component");
        jobId = ApiValidation.stableCode(jobId, "jobId");
        if (catalogGeneration < 0) throw new IllegalArgumentException("catalogGeneration must be nonnegative");
    }
}
