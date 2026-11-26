package com.ghostlock.plugin.api.v2;

public interface PreparationEntryPoint {
    PreparationJob createJob(PreparationJobContext context) throws PluginException;
}
