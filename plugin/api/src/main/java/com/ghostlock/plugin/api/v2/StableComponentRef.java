package com.ghostlock.plugin.api.v2;

public record StableComponentRef(StablePackageRef stablePackage, String componentId) {
    public StableComponentRef {
        stablePackage = ApiValidation.nonNull(stablePackage, "stablePackage");
        componentId = ApiValidation.stableCode(componentId, "componentId");
    }
}
