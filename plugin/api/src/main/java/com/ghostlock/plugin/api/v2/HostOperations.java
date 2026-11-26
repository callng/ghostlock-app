package com.ghostlock.plugin.api.v2;

public interface HostOperations {
    HostOperationHandle open(String declaredSlotId) throws PluginException;
}
