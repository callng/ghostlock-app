package com.ghostlock.plugin.api.v2;

public interface MaterializedArtifactLease extends AutoCloseable {
    String opaquePath();

    @Override
    void close() throws PluginException;
}
