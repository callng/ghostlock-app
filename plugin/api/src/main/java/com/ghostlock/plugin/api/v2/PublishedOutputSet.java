package com.ghostlock.plugin.api.v2;

import java.util.Map;

public record PublishedOutputSet(
        Map<String, PluginDocumentHandle> documents,
        Map<String, PluginArtifactHandle> artifacts) {
    public PublishedOutputSet {
        documents = ApiValidation.map(documents, "documents");
        artifacts = ApiValidation.map(artifacts, "artifacts");
        documents.keySet().forEach(key -> ApiValidation.stableCode(key, "document output id"));
        artifacts.keySet().forEach(key -> ApiValidation.stableCode(key, "artifact output id"));
        if (documents.keySet().stream().anyMatch(artifacts::containsKey)) {
            throw new IllegalArgumentException("output id appears as both document and artifact");
        }
    }
}
