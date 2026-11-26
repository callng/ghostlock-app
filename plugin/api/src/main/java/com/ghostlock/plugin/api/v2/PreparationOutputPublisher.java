package com.ghostlock.plugin.api.v2;

public interface PreparationOutputPublisher {
    OutputBatch beginBatch(long inputRevision) throws PluginException;
}
