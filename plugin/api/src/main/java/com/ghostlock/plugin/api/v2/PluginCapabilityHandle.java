package com.ghostlock.plugin.api.v2;

public interface PluginCapabilityHandle extends AutoCloseable {
    PluginCapabilityDescriptor descriptor();
    CapabilityResult invoke(String operationId, PluginValue request) throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
