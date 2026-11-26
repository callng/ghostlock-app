package com.ghostlock.plugin.api.v2;

public interface BackendRunContext {
    PluginRunIdentity identity();
    PluginDocumentHandle executionConfiguration();
    ProviderBindingView providers();
    DependencyView dependencies();
    HostOperations hostOperations();
    PluginCancellation cancellation();
    PluginLogSink logs();
    PluginValueBudget valueBudget();
}
