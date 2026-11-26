package com.ghostlock.plugin.api.v2;

public interface PluginLogSink {
    void emit(PluginLogEvent event);
}
