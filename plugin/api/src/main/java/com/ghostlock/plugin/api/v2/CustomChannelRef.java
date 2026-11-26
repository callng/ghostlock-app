package com.ghostlock.plugin.api.v2;

import java.util.UUID;

public record CustomChannelRef(
        UUID channelId,
        PluginSessionIdentity uiSession,
        PluginSessionIdentity runtimeExecution,
        long catalogGeneration) {
    public CustomChannelRef {
        channelId = ApiValidation.nonNull(channelId, "channelId");
        uiSession = ApiValidation.nonNull(uiSession, "uiSession");
        runtimeExecution = ApiValidation.nonNull(runtimeExecution, "runtimeExecution");
        if (!uiSession.component().equals(runtimeExecution.component())) {
            throw new IllegalArgumentException("channel endpoints must bind the same exact component");
        }
        if (catalogGeneration < 0
                || uiSession.catalogGeneration() != catalogGeneration
                || runtimeExecution.catalogGeneration() != catalogGeneration) {
            throw new IllegalArgumentException("channel catalog generation mismatch");
        }
    }
}
