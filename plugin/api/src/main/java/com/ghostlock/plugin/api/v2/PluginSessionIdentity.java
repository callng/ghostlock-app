package com.ghostlock.plugin.api.v2;

import java.util.UUID;

public record PluginSessionIdentity(UUID instanceId, ExactComponentRef component, long catalogGeneration) {
    public PluginSessionIdentity {
        instanceId = ApiValidation.nonNull(instanceId, "instanceId");
        component = ApiValidation.nonNull(component, "component");
        if (catalogGeneration < 0) throw new IllegalArgumentException("catalogGeneration must be nonnegative");
    }
}
