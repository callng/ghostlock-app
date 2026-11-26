package com.ghostlock.plugin.api.v2;

public interface CapabilityOpenContext {
    PluginSessionIdentity identity();
    ExactExportRef export();
    DependencyView dependencies();
    HostOperations hostOperations();
    PluginCancellation cancellation();
    PluginLogSink logs();
    PluginValueBudget valueBudget();
}
