package com.ghostlock.plugin.api.v2;

public record PluginDocumentDescriptor(
        String schemaId,
        ContractVersion schemaVersion,
        String objectId,
        Sha256 contentSha256,
        PluginProvenance provenance) {
    public PluginDocumentDescriptor {
        schemaId = ApiValidation.stableCode(schemaId, "schemaId");
        schemaVersion = ApiValidation.nonNull(schemaVersion, "schemaVersion");
        objectId = ApiValidation.text(objectId, "objectId");
        contentSha256 = ApiValidation.nonNull(contentSha256, "contentSha256");
        provenance = ApiValidation.nonNull(provenance, "provenance");
    }
}
