package com.ghostlock.plugin.api.v2;

public record PluginArtifactDescriptor(
        String kindId,
        TargetVariant target,
        String objectId,
        Sha256 contentSha256,
        PluginProvenance provenance) {
    public PluginArtifactDescriptor {
        kindId = ApiValidation.stableCode(kindId, "kindId");
        target = ApiValidation.nonNull(target, "target");
        objectId = ApiValidation.text(objectId, "objectId");
        contentSha256 = ApiValidation.nonNull(contentSha256, "contentSha256");
        provenance = ApiValidation.nonNull(provenance, "provenance");
    }
}
