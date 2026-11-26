package com.ghostlock.plugin.api.v2;

public record PluginValueBudget(
        int maxDepth,
        long maxNodes,
        long maxStringUtf8Bytes,
        long maxByteValueBytes,
        long maxCanonicalBytes) {
    public PluginValueBudget {
        if (maxDepth < 1 || maxNodes < 1 || maxStringUtf8Bytes < 1
                || maxByteValueBytes < 1 || maxCanonicalBytes < 1) {
            throw new IllegalArgumentException("value budget limits must be positive");
        }
    }
}
