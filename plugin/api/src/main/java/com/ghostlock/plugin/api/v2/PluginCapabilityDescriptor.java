package com.ghostlock.plugin.api.v2;

import java.util.List;
import java.util.Set;

public record PluginCapabilityDescriptor(
        ExactExportRef export,
        Set<CapabilityVisibility> visibility,
        List<CapabilityOperationDescriptor> operations) {
    public PluginCapabilityDescriptor {
        export = ApiValidation.nonNull(export, "export");
        visibility = ApiValidation.set(visibility, "visibility");
        operations = ApiValidation.list(operations, "operations");
        ApiValidation.unique(operations.stream().map(CapabilityOperationDescriptor::operationId).toList(),
                "operation ids");
    }
}
