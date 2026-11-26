package com.ghostlock.plugin.api.v2;

public interface PreparationInputs {
    PluginDocumentHandle document(String declaredInputId) throws PluginException;
    PluginArtifactHandle artifact(String declaredInputId) throws PluginException;
}
