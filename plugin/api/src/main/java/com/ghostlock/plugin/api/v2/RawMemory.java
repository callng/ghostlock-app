package com.ghostlock.plugin.api.v2;

public final class RawMemory {
    private RawMemory() {}

    public static RawMemoryCapability open(PluginCapabilityHandle ownedHandle) throws PluginException {
        ApiValidation.nonNull(ownedHandle, "ownedHandle");
        try {
            RawMemoryAdapter.validateDescriptor(ownedHandle.descriptor());
            return new RawMemoryAdapter(ownedHandle);
        } catch (PluginException exception) {
            closeAfterFailedOpen(ownedHandle, exception);
            throw exception;
        } catch (RuntimeException exception) {
            PluginException failure = new PluginException(
                    PluginFailureCode.CONTRACT_FAILURE, "invalid raw-memory capability descriptor");
            closeAfterFailedOpen(ownedHandle, failure);
            throw failure;
        }
    }

    private static void closeAfterFailedOpen(
            PluginCapabilityHandle handle, PluginException primary) throws PluginException {
        try {
            handle.close();
        } catch (PluginException cleanup) {
            primary.addSuppressed(cleanup);
        }
    }
}
