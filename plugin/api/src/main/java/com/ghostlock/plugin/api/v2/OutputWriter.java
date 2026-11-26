package com.ghostlock.plugin.api.v2;

import java.io.OutputStream;

public interface OutputWriter extends AutoCloseable {
    OutputStream stream() throws PluginException;

    @Override
    void close() throws PluginException;
}
