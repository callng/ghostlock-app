package com.ghostlock.plugin.api.v2;

import java.io.InputStream;

public interface PluginDocumentHandle {
    PluginDocumentDescriptor descriptor();
    InputStream openStream() throws PluginException;
}
