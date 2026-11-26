package com.ghostlock.plugin.api.v2;

public interface BackendEntryPoint {
    BackendRun createRun(BackendRunContext context) throws PluginException;
}
