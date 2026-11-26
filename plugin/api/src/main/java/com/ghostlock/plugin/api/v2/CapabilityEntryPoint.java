package com.ghostlock.plugin.api.v2;

public interface CapabilityEntryPoint {
    CapabilitySession open(CapabilityOpenContext context) throws PluginException;
}
