package com.ghostlock.plugin.api.v2;

public record ExactExportRef(
        ExactComponentRef component,
        String exportId,
        String contractId,
        ContractVersion contractVersion) {
    public ExactExportRef {
        component = ApiValidation.nonNull(component, "component");
        exportId = ApiValidation.stableCode(exportId, "exportId");
        contractId = ApiValidation.stableCode(contractId, "contractId");
        contractVersion = ApiValidation.nonNull(contractVersion, "contractVersion");
    }
}
