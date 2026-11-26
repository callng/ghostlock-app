package com.ghostlock.plugin.api.v2;

public record DeclaredDocumentInput(
        String inputId,
        String schemaId,
        ContractVersion schemaVersion) implements DeclaredInputRef {
    public DeclaredDocumentInput {
        inputId = ApiValidation.stableCode(inputId, "inputId");
        schemaId = ApiValidation.stableCode(schemaId, "schemaId");
        schemaVersion = ApiValidation.nonNull(schemaVersion, "schemaVersion");
    }

    @Override
    public OutputKind kind() {
        return OutputKind.DOCUMENT;
    }
}
