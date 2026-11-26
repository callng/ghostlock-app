package com.ghostlock.plugin.api.v2;

public interface PreparationJobContext {
    PluginJobIdentity identity();
    String jobId();
    long inputRevision();
    PreparationInputs inputs();
    DependencyView dependencies();
    HostOperations hostOperations();
    PreparationOutputPublisher outputs();
    PluginCancellation cancellation();
    PluginLogSink logs();
    PluginValueBudget valueBudget();
}
