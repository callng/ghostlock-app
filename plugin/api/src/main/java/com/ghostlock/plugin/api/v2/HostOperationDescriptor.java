package com.ghostlock.plugin.api.v2;

import java.util.List;

public record HostOperationDescriptor(
        String declaredSlotId,
        String contractId,
        ContractVersion contractVersion,
        List<CapabilityOperationDescriptor> operations) {
    public HostOperationDescriptor {
        declaredSlotId = ApiValidation.stableCode(declaredSlotId, "declaredSlotId");
        contractId = ApiValidation.stableCode(contractId, "contractId");
        contractVersion = ApiValidation.nonNull(contractVersion, "contractVersion");
        operations = ApiValidation.list(operations, "operations");
        ApiValidation.unique(operations.stream().map(CapabilityOperationDescriptor::operationId).toList(),
                "operation ids");
    }
}
