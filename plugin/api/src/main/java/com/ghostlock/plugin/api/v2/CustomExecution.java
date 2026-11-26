package com.ghostlock.plugin.api.v2;

public interface CustomExecution extends AutoCloseable {
    CustomExecutionReport execute(ScriptArtifact script) throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
