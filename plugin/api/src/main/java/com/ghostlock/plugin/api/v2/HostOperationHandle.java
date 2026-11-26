package com.ghostlock.plugin.api.v2;

public interface HostOperationHandle extends AutoCloseable {
    HostOperationDescriptor descriptor();
    HostOperationResult invoke(String operationId, PluginValue request) throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
