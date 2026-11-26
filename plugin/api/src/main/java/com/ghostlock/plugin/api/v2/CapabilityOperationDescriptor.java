package com.ghostlock.plugin.api.v2;

public record CapabilityOperationDescriptor(
        String operationId,
        String requestSchemaId,
        String responseSchemaId) {
    public CapabilityOperationDescriptor {
        operationId = ApiValidation.stableCode(operationId, "operationId");
        requestSchemaId = ApiValidation.stableCode(requestSchemaId, "requestSchemaId");
        responseSchemaId = ApiValidation.stableCode(responseSchemaId, "responseSchemaId");
    }
}
