package com.ghostlock.plugin.api.v2;

public interface CustomExecutorEntryPoint {
    CustomExecution createExecution(CustomExecutionContext context) throws PluginException;
}
