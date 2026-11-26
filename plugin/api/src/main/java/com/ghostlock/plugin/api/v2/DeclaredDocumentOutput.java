package com.ghostlock.plugin.api.v2;

public record DeclaredDocumentOutput(
        String outputId,
        String schemaId,
        ContractVersion schemaVersion) implements DeclaredOutputRef {
    public DeclaredDocumentOutput {
        outputId = ApiValidation.stableCode(outputId, "outputId");
        schemaId = ApiValidation.stableCode(schemaId, "schemaId");
        schemaVersion = ApiValidation.nonNull(schemaVersion, "schemaVersion");
    }

    @Override
    public OutputKind kind() {
        return OutputKind.DOCUMENT;
    }
}
