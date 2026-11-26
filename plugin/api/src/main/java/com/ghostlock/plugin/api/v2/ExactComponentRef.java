package com.ghostlock.plugin.api.v2;

public record ExactComponentRef(
        ExactPackageRef exactPackage,
        String componentId,
        PluginComponentKind kind) {
    public ExactComponentRef {
        exactPackage = ApiValidation.nonNull(exactPackage, "exactPackage");
        componentId = ApiValidation.stableCode(componentId, "componentId");
        kind = ApiValidation.nonNull(kind, "kind");
    }
}
