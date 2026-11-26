package com.ghostlock.plugin.api.v2;

public interface ProviderBindingView {
    ExactProviderBinding binding(String providerSlotId) throws PluginException;
}
