package com.ghostlock.plugin.api.v2;

public interface OwnedMemoryRegion extends AutoCloseable {
    RawRegionFacts facts();
    RawTransferResult read(long offset, int length) throws PluginException;
    RawTransferResult write(long offset, byte[] bytes) throws PluginException;
    void free() throws PluginException;

    @Override
    void close() throws PluginException;
}
