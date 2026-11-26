package com.ghostlock.plugin.api.v2;

public record StablePackageRef(String publisherId, String packageId) {
    public StablePackageRef {
        publisherId = ApiValidation.stableCode(publisherId, "publisherId");
        packageId = ApiValidation.stableCode(packageId, "packageId");
    }
}
