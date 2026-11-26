package com.ghostlock.plugin.api.v2;

public interface PluginValueHandleResolver {
    PluginDocumentHandle document(PluginDocumentDescriptor descriptor) throws PluginException;
    PluginArtifactHandle artifact(PluginArtifactDescriptor descriptor) throws PluginException;
}
