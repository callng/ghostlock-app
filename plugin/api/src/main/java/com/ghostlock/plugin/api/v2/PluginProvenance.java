package com.ghostlock.plugin.api.v2;

import java.util.Optional;

public record PluginProvenance(
        ProvenanceKind kind,
        ExactPackageRef producer,
        Optional<String> sourceLabel) {
    public PluginProvenance {
        kind = ApiValidation.nonNull(kind, "kind");
        producer = ApiValidation.nonNull(producer, "producer");
        sourceLabel = ApiValidation.optional(sourceLabel, "sourceLabel")
                .map(value -> ApiValidation.text(value, "sourceLabel"));
    }
}
