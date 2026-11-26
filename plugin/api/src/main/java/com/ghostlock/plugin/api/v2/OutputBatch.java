package com.ghostlock.plugin.api.v2;

public interface OutputBatch extends AutoCloseable {
    OutputWriter open(String declaredOutputId) throws PluginException;
    PublishedOutputSet publish() throws PluginException;
    void abort() throws PluginException;

    @Override
    void close() throws PluginException;
}
