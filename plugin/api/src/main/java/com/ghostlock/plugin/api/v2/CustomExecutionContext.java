package com.ghostlock.plugin.api.v2;

public interface CustomExecutionContext {
    PluginSessionIdentity identity();
    CapabilityDirectory capabilities();
    HostOperations hostOperations();
    CustomRuntimeInbox messages();
    PluginCancellation cancellation();
    PluginLogSink logs();
    PluginValueBudget valueBudget();
}
