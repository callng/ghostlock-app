package com.ghostlock.plugin.api.v2;

import java.util.List;

public interface RawMemoryCapability extends AutoCloseable {
    PluginCapabilityDescriptor descriptor();
    List<RawAddressSpace> addressSpaces() throws PluginException;
    RawTransferResult read(RawAddressSpaceId space, UnsignedAddress address, int length)
            throws PluginException;
    RawTransferResult write(RawAddressSpaceId space, UnsignedAddress address, byte[] bytes)
            throws PluginException;
    OwnedMemoryRegion allocate(RawAddressSpaceId space, long length, long alignment)
            throws PluginException;
    RawRegionFacts query(RawAddressSpaceId space, UnsignedAddress address) throws PluginException;
    void requestStop();

    @Override
    void close() throws PluginException;
}
