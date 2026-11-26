package com.ghostlock.plugin.api.v2;

public interface PreparationJob extends AutoCloseable {
    PreparationResult execute() throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
