package com.ghostlock.plugin.api.v2;

import java.io.InputStream;

public interface PluginArtifactHandle {
    PluginArtifactDescriptor descriptor();
    InputStream openStream() throws PluginException;
    MaterializedArtifactLease materializeReadOnly() throws PluginException;
}
