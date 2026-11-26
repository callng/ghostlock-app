package com.ghostlock.plugin.api.v2;

import java.util.List;

public interface CapabilityDirectory {
    List<PluginCapabilityDescriptor> list();
    PluginCapabilityHandle open(ExactExportRef export) throws PluginException;
}
