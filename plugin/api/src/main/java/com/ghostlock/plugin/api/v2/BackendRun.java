package com.ghostlock.plugin.api.v2;

public interface BackendRun extends AutoCloseable {
    BackendRunReport execute() throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
