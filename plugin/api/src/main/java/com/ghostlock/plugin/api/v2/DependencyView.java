package com.ghostlock.plugin.api.v2;

public interface DependencyView {
    PluginCapabilityHandle openCapability(String dependencySlotId) throws PluginException;
    PublishedOutputSet openStatic(String dependencySlotId) throws PluginException;
}
